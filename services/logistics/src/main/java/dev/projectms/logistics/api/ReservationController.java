package dev.projectms.logistics.api;

import dev.projectms.logistics.domain.ReservationService;
import dev.projectms.logistics.domain.dto.ReservationRequest;
import dev.projectms.logistics.domain.dto.ReservationResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
public class ReservationController {
  private final ReservationService reservationService;

  public ReservationController(ReservationService reservationService) {
    this.reservationService = reservationService;
  }

  @PutMapping("/internal/reservation-attempts/{attemptId}")
  public ReservationResult reserve(
    @PathVariable("attemptId") UUID attemptId,
    @Valid @RequestBody ReservationRequest request
  ) {
    return reservationService.reserve(attemptId, request.missionId(), request.fuelSku(), request.quantity());
  }

  @ExceptionHandler(ReservationService.AttemptConflictException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  public void attemptConflict() { }
}
