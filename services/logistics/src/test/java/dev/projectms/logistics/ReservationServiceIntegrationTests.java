package dev.projectms.logistics;

import dev.projectms.logistics.domain.ReservationService;
import dev.projectms.logistics.domain.dto.ReservationResult;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class ReservationServiceIntegrationTests {
  @Autowired ReservationService reservations;
  @Autowired JdbcTemplate jdbc;

  private final String sku = "TEST-" + UUID.randomUUID();
  private final UUID missionId = UUID.randomUUID();

  @BeforeEach
  void seedStock() {
    jdbc.update("insert into logistics.inventory_items (sku, available_quantity) values (?, 10)", sku);
  }

  @Test
  void successfulReservationAndReplayDeductStockOnce() {
    UUID attemptId = UUID.randomUUID();
    ReservationResult first = reservations.reserve(attemptId, missionId, sku, 4);

    assertEquals(ReservationResult.Status.RESERVED, first.status());
    assertNotNull(first.reservationId());
    assertEquals(first, reservations.reserve(attemptId, missionId, sku, 4));
    assertEquals(6, availableQuantity());
    assertEquals(1, attemptCount());
    assertEquals(1, reservationCount());
    assertThrows(ReservationService.AttemptConflictException.class,
      () -> reservations.reserve(attemptId, missionId, sku, 5));
    assertEquals(6, availableQuantity());
    assertEquals(1, reservationCount());
  }

  @Test
  void rejectionIsPersistedAndReplayedWithoutReducingStock() {
    UUID attemptId = UUID.randomUUID();
    ReservationResult first = reservations.reserve(attemptId, missionId, sku, 11);

    assertEquals(ReservationResult.Status.REJECTED, first.status());
    assertNotNull(first.rejectionReason());
    assertEquals(first, reservations.reserve(attemptId, missionId, sku, 11));
    assertEquals(10, availableQuantity());
    assertEquals(1, attemptCount());
    assertEquals(0, reservationCount());
  }

  @Test
  void concurrentReplaysCreateOneReservation() throws Exception {
    UUID attemptId = UUID.randomUUID();
    List<ReservationResult> results = reserveConcurrently(attemptId, attemptId);

    assertEquals(results.getFirst(), results.getLast());
    assertEquals(ReservationResult.Status.RESERVED, results.getFirst().status());
    assertEquals(0, availableQuantity());
    assertEquals(1, attemptCount());
    assertEquals(1, reservationCount());
  }

  @Test
  void concurrentDifferentAttemptsCannotOversellLastUnits() throws Exception {
    List<ReservationResult> results = reserveConcurrently(UUID.randomUUID(), UUID.randomUUID());

    assertEquals(1L, results.stream().filter(r -> r.status() == ReservationResult.Status.RESERVED).count());
    assertEquals(1L, results.stream().filter(r -> r.status() == ReservationResult.Status.REJECTED).count());
    assertEquals(0, availableQuantity());
    assertEquals(2, attemptCount());
    assertEquals(1, reservationCount());
  }

  private List<ReservationResult> reserveConcurrently(UUID firstId, UUID secondId) throws Exception {
    try (var executor = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var first = executor.submit(() -> {
        start.await();
        return reservations.reserve(firstId, missionId, sku, 10);
      });
      var second = executor.submit(() -> {
        start.await();
        return reservations.reserve(secondId, missionId, sku, 10);
      });
      start.countDown();
      return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    }
  }

  private Integer availableQuantity() {
    return java.util.Objects.requireNonNull(jdbc.queryForObject(
      "select available_quantity from logistics.inventory_items where sku = ?", Integer.class, sku));
  }

  private Integer attemptCount() {
    return java.util.Objects.requireNonNull(jdbc.queryForObject(
      "select count(*) from logistics.reservation_attempts where fuel_sku = ?", Integer.class, sku));
  }

  private Integer reservationCount() {
    return java.util.Objects.requireNonNull(jdbc.queryForObject("""
      select count(*) from logistics.reservations r
      join logistics.reservation_attempts a on a.attempt_id = r.attempt_id
      where a.fuel_sku = ?
      """, Integer.class, sku));
  }
}
