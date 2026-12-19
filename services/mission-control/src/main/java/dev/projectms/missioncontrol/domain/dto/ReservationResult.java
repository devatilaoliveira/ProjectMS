package dev.projectms.missioncontrol.domain.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReservationResult(
  Status status,
  @Nullable UUID reservationId,
  @Nullable String rejectionReason
) {
  public enum Status { RESERVED, REJECTED }
}
