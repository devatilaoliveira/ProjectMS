package dev.projectms.logistics.domain.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record ReservationRequest(
  @NotNull UUID missionId,
  @NotBlank String fuelSku,
  @NotNull @Positive Integer quantity
  ) {}
