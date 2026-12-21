package dev.projectms.logistics.domain;

import dev.projectms.logistics.domain.dto.ReservationResult;
import dev.projectms.logistics.persistence.InventoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ReservationService {
  private final InventoryRepository inventory;

  public ReservationService(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public ReservationResult reserve(UUID attemptId, UUID missionId, String fuelSku, int quantity) {

    log.atInfo()
      .addKeyValue("missionId", missionId)
      .addKeyValue("preparationAttemptId", attemptId)
      .log("Processing fuel reservation");

    if (!inventory.claimAttempt(attemptId, missionId, fuelSku, quantity)) {
      var saved = inventory.getAttempt(attemptId);
      if (!saved.missionId().equals(missionId)
        || !saved.fuelSku().equals(fuelSku)
        || saved.quantity() != quantity) {
        throw new AttemptConflictException();
      }
      return saved.result();
    }

    if (!inventory.deductInventory(fuelSku, quantity)) {
      String reason = "Insufficient inventory for " + fuelSku;
      inventory.saveRejection(attemptId, reason);
      return ReservationResult.rejected(attemptId, reason);
    }

    UUID reservationId = inventory.saveReservation(attemptId);
    return ReservationResult.reserved(attemptId, reservationId);
  }

  public static final class AttemptConflictException extends RuntimeException {}
}
