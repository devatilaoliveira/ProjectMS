package dev.projectms.missioncontrol.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Mission(
  UUID missionId,
  UUID preparationAttemptId,
  String missionName,
  int fuelUnits,
  Status status,
  @Nullable ReservationResult reservationResult
) {
  public enum Status {
    PENDING, PENDING_RECONCILIATION, RESOURCES_RESERVED, REJECTED
  }

  public boolean pending() {
    return status == Status.PENDING || status == Status.PENDING_RECONCILIATION;
  }
}
