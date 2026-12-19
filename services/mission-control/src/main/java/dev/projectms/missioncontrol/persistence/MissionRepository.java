package dev.projectms.missioncontrol.persistence;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MissionRepository {
  private static final String SELECT_MISSION = """
    select m.mission_id, m.mission_name, m.fuel_units,
           a.preparation_attempt_id, a.status,
           a.reservation_id, a.rejection_reason
    from mission_control.missions m
    join mission_control.preparation_attempts a on a.mission_id = m.mission_id
    """;

  private final JdbcTemplate jdbc;

  public MissionRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Mission createOrLoad(String key, String missionName, int fuelUnits) {
    var inserted = jdbc.query("""
        insert into mission_control.missions (idempotency_key, mission_name, fuel_units)
        values (?, ?, ?)
        on conflict (idempotency_key) do nothing
        returning mission_id
        """, (row, rowNumber) ->
        Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
      key, missionName, fuelUnits);

    if (!inserted.isEmpty()) {
      jdbc.update("""
        insert into mission_control.preparation_attempts (mission_id)
        values (?)
        """, inserted.getFirst());
    }

    return findMission(SELECT_MISSION + " where m.idempotency_key = ?", key)
      .orElseThrow();
  }

  public Optional<Mission> findById(UUID missionId) {
    return findMission(SELECT_MISSION + " where m.mission_id = ?", missionId);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Mission recordResult(UUID missionId, ReservationResult result) {
    Mission.Status status = result.status() == ReservationResult.Status.RESERVED
      ? Mission.Status.RESOURCES_RESERVED : Mission.Status.REJECTED;

    jdbc.update("""
      update mission_control.preparation_attempts
      set status = ?, reservation_id = ?, rejection_reason = ?
      where mission_id = ?
        and status in ('PENDING', 'PENDING_RECONCILIATION')
      """, status.name(), result.reservationId(), result.rejectionReason(), missionId);

    return findById(missionId).orElseThrow();
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Mission markPendingReconciliation(UUID missionId) {
    jdbc.update("""
      update mission_control.preparation_attempts
      set status = 'PENDING_RECONCILIATION'
      where mission_id = ? and status = 'PENDING'
      """, missionId);

    return findById(missionId).orElseThrow();
  }

  private Optional<Mission> findMission(String sql, Object parameter) {
    return jdbc.query(sql, (row, rowNumber) -> {
      Mission.Status status = Mission.Status.valueOf(Objects.requireNonNull(row.getString("status")));

      @Nullable ReservationResult result = switch (status) {
        case PENDING, PENDING_RECONCILIATION -> null;
        case RESOURCES_RESERVED -> new ReservationResult(
          ReservationResult.Status.RESERVED,
          Objects.requireNonNull(row.getObject("reservation_id", UUID.class)),
          null);
        case REJECTED -> new ReservationResult(
          ReservationResult.Status.REJECTED, null,
          Objects.requireNonNull(row.getString("rejection_reason")));
      };

      return new Mission(
        Objects.requireNonNull(row.getObject("mission_id", UUID.class)),
        Objects.requireNonNull(row.getObject("preparation_attempt_id", UUID.class)),
        Objects.requireNonNull(row.getString("mission_name")),
        row.getInt("fuel_units"),
        status,
        result);
    }, parameter).stream().findFirst();
  }
}
