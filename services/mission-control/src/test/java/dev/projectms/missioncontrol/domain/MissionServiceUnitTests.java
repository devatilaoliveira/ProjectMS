package dev.projectms.missioncontrol.domain;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import dev.projectms.missioncontrol.persistence.MissionRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MissionServiceUnitTests {
  private static final String KEY = "mission-key";
  private static final String NAME = "Lunar Survey";
  private static final int FUEL_UNITS = 10;

  @Mock MissionRepository missions;
  @Mock LogisticsClient logistics;

  private MissionService service;
  private final UUID missionId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    service = new MissionService(missions, logistics);
  }

  @Test
  void completedMissionReturnsStoredResultWithoutCallingLogisticsAgain() {
    var result = new ReservationResult(ReservationResult.Status.RESERVED, UUID.randomUUID(), null);
    var saved = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.RESOURCES_RESERVED, result);
    when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(saved);

    assertEquals(saved, service.createOrResume(KEY, NAME, FUEL_UNITS));
    verifyNoInteractions(logistics);
  }

  @Test
  void sameKeyWithDifferentRequestConflictsBeforeCallingLogistics() {
    var pending = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.PENDING, null);
    when(missions.createOrLoad(KEY, NAME, 20)).thenReturn(pending);
    when(missions.createOrLoad(KEY, "Other mission", FUEL_UNITS)).thenReturn(pending);

    assertThrows(MissionService.IdempotencyConflictException.class,
      () -> service.createOrResume(KEY, NAME, 20));
    assertThrows(MissionService.IdempotencyConflictException.class,
      () -> service.createOrResume(KEY, "Other mission", FUEL_UNITS));
    verifyNoInteractions(logistics);
  }

  @Test
  void knownRejectionIsRecordedAsATerminalResult() {
    var pending = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.PENDING, null);
    var result = new ReservationResult(ReservationResult.Status.REJECTED, null, "Insufficient inventory");
    var rejected = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.REJECTED, result);
    when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
    when(logistics.reserve(pending)).thenReturn(Optional.of(result));
    when(missions.recordResult(missionId, result)).thenReturn(rejected);

    assertEquals(rejected, service.createOrResume(KEY, NAME, FUEL_UNITS));
  }

  @Test
  void unknownReservationOutcomeIsMarkedForReconciliation() {
    var pending = new Mission(missionId, attemptId, NAME, FUEL_UNITS, Mission.Status.PENDING, null);
    var reconciliation = new Mission(missionId, attemptId, NAME, FUEL_UNITS,
      Mission.Status.PENDING_RECONCILIATION, null);
    when(missions.createOrLoad(KEY, NAME, FUEL_UNITS)).thenReturn(pending);
    when(logistics.reserve(pending)).thenReturn(Optional.empty());
    when(missions.markPendingReconciliation(missionId)).thenReturn(reconciliation);

    assertEquals(reconciliation, service.createOrResume(KEY, NAME, FUEL_UNITS));
  }
}
