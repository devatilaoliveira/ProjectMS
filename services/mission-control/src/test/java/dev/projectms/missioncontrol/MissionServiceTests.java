package dev.projectms.missioncontrol;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class MissionServiceTests {
  @Autowired MissionService missions;
  @Autowired JdbcTemplate jdbc;
  @MockitoBean LogisticsClient logistics;

  private final String key = "test-" + UUID.randomUUID();

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from mission_control.missions where idempotency_key = ?", key);
  }

  @Test
  void concurrentRequestsShareOneMissionAndAttempt() throws Exception {
    var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
    when(logistics.reserve(any(Mission.class))).thenReturn(Optional.of(result));

    try (var executor = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var first = executor.submit(() -> {
        start.await();
        return missions.createOrResume(key, "Lunar Survey", 10);
      });
      var second = executor.submit(() -> {
        start.await();
        return missions.createOrResume(key, "Lunar Survey", 10);
      });

      start.countDown();
      Mission a = first.get(10, TimeUnit.SECONDS);
      Mission b = second.get(10, TimeUnit.SECONDS);

      assertEquals(a, b);
      assertEquals(Mission.Status.RESOURCES_RESERVED, a.status());
      assertEquals(1, jdbc.queryForObject("""
        select count(*) from mission_control.missions m
        join mission_control.preparation_attempts a on a.mission_id = m.mission_id
        where m.idempotency_key = ?
        """, Integer.class, key));
    }
  }

  @Test
  void sameKeyWithDifferentPayloadConflicts() {
    var result = new ReservationResult(ReservationResult.Status.REJECTED, null, "Insufficient inventory");
    when(logistics.reserve(any(Mission.class))).thenReturn(Optional.of(result));

    Mission saved = missions.createOrResume(key, "Lunar Survey", 10);
    assertEquals(Mission.Status.REJECTED, saved.status());
    assertEquals(saved, missions.createOrResume(key, "Lunar Survey", 10));
    assertThrows(MissionService.IdempotencyConflictException.class,
      () -> missions.createOrResume(key, "Lunar Survey", 20));
  }

  @Test
  void pendingMissionCanResumeTheSameAttempt() {
    var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
    when(logistics.reserve(any(Mission.class)))
      .thenReturn(Optional.empty())
      .thenReturn(Optional.of(result));

    Mission pending = missions.createOrResume(key, "Lunar Survey", 10);
    assertEquals(Mission.Status.PENDING_RECONCILIATION, pending.status());
    assertEquals(pending, missions.findById(pending.missionId()).orElseThrow());

    Mission resumed = missions.createOrResume(key, "Lunar Survey", 10);
    assertEquals(pending.missionId(), resumed.missionId());
    assertEquals(pending.preparationAttemptId(), resumed.preparationAttemptId());
    assertEquals(Mission.Status.RESOURCES_RESERVED, resumed.status());
    assertEquals(result, resumed.reservationResult());
  }
}
