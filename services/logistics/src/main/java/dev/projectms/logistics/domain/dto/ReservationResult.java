package dev.projectms.logistics.domain.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReservationResult(
  UUID attemptId,
  Status status,
  @Nullable UUID reservationId,
  @Nullable String rejectionReason) {

  public enum Status { RESERVED, REJECTED }

  public static ReservationResult reserved(UUID attemptId, UUID reservationId) {
    return new ReservationResult(attemptId, Status.RESERVED, reservationId, null);
  }

  public static ReservationResult rejected(UUID attemptId, String reason) {
    return new ReservationResult(attemptId, Status.REJECTED, null, reason);
  }
}
