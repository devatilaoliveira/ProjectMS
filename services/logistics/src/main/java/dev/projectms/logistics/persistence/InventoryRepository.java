package dev.projectms.logistics.persistence;

import dev.projectms.logistics.domain.dto.ReservationResult;

import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryRepository {
  private final JdbcTemplate jdbc;

  public InventoryRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public boolean claimAttempt(UUID attemptId, UUID missionId, String fuelSku, int quantity) {
    return jdbc.update("""
      insert into logistics.reservation_attempts (attempt_id, mission_id, fuel_sku, quantity)
      values (?, ?, ?, ?)
      on conflict (attempt_id) do nothing
      """, attemptId, missionId, fuelSku, quantity) == 1;
  }

  public boolean deductInventory(String fuelSku, int quantity) {
    return jdbc.update("""
      update logistics.inventory_items
      set available_quantity = available_quantity - ?
      where sku = ? and available_quantity >= ?
      """, quantity, fuelSku, quantity) == 1;
  }

  public UUID saveReservation(UUID attemptId) {
    return Objects.requireNonNull(jdbc.queryForObject("""
      insert into logistics.reservations (attempt_id)
      values (?)
      returning reservation_id
      """, UUID.class, attemptId));
  }

  public void saveRejection(UUID attemptId, String reason) {
    jdbc.update("""
      update logistics.reservation_attempts
      set rejection_reason = ?
      where attempt_id = ?
      """, reason, attemptId);
  }

  public StoredAttempt getAttempt(UUID attemptId) {
    return Objects.requireNonNull(jdbc.queryForObject("""
      select a.mission_id, a.fuel_sku, a.quantity, a.rejection_reason, r.reservation_id
      from logistics.reservation_attempts a
      left join logistics.reservations r on r.attempt_id = a.attempt_id
      where a.attempt_id = ?
      """, (row, rowNumber) -> {
      UUID reservationId = row.getObject("reservation_id", UUID.class);
      ReservationResult result = reservationId != null
        ? ReservationResult.reserved(attemptId, reservationId)
        : ReservationResult.rejected(attemptId,
        Objects.requireNonNull(row.getString("rejection_reason")));
      return new StoredAttempt(
        Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
        Objects.requireNonNull(row.getString("fuel_sku")),
        row.getInt("quantity"),
        result);
    }, attemptId));
  }

  public record StoredAttempt(UUID missionId, String fuelSku, int quantity, ReservationResult result) {
  }
}
