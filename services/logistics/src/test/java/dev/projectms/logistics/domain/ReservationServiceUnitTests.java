package dev.projectms.logistics.domain;

import dev.projectms.logistics.domain.dto.ReservationResult;
import dev.projectms.logistics.persistence.InventoryRepository;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReservationServiceUnitTests {
  private static final String SKU = "FUEL-UNIT";
  private final UUID attemptId = UUID.randomUUID();
  private final UUID missionId = UUID.randomUUID();

  @Mock InventoryRepository inventory;
  private ReservationService service;

  @BeforeEach
  void setUp() {
    service = new ReservationService(inventory);
  }

  @Test
  void sufficientStockCreatesReservation() {
    UUID reservationId = UUID.randomUUID();
    when(inventory.claimAttempt(attemptId, missionId, SKU, 10)).thenReturn(true);
    when(inventory.deductInventory(SKU, 10)).thenReturn(true);
    when(inventory.saveReservation(attemptId)).thenReturn(reservationId);

    assertEquals(ReservationResult.reserved(attemptId, reservationId),
      service.reserve(attemptId, missionId, SKU, 10));
  }

  @Test
  void insufficientStockPersistsRejection() {
    when(inventory.claimAttempt(attemptId, missionId, SKU, 10)).thenReturn(true);
    when(inventory.deductInventory(SKU, 10)).thenReturn(false);

    assertEquals(ReservationResult.rejected(attemptId, "Insufficient inventory for " + SKU),
      service.reserve(attemptId, missionId, SKU, 10));
    verify(inventory).saveRejection(attemptId, "Insufficient inventory for " + SKU);
    verify(inventory, never()).saveReservation(attemptId);
  }

  @Test
  void identicalReplayReturnsStoredReservationWithoutDeductingAgain() {
    var saved = ReservationResult.reserved(attemptId, UUID.randomUUID());
    when(inventory.claimAttempt(attemptId, missionId, SKU, 10)).thenReturn(false);
    when(inventory.getAttempt(attemptId))
      .thenReturn(new InventoryRepository.StoredAttempt(missionId, SKU, 10, saved));

    assertEquals(saved, service.reserve(attemptId, missionId, SKU, 10));
    verify(inventory, never()).deductInventory(SKU, 10);
    verify(inventory, never()).saveReservation(attemptId);
  }

  @Test
  void changedQuantityForExistingAttemptConflicts() {
    var saved = ReservationResult.reserved(attemptId, UUID.randomUUID());
    when(inventory.claimAttempt(attemptId, missionId, SKU, 20)).thenReturn(false);
    when(inventory.getAttempt(attemptId))
      .thenReturn(new InventoryRepository.StoredAttempt(missionId, SKU, 10, saved));

    assertThrows(ReservationService.AttemptConflictException.class,
      () -> service.reserve(attemptId, missionId, SKU, 20));
    verify(inventory, never()).deductInventory(SKU, 20);
  }
}
