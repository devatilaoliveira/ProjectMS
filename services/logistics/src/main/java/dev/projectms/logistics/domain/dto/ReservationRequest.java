package dev.projectms.logistics.domain.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record ReservationRequest(
  @NotNull UUID missionId,
  @NotBlank @Size(max = 64) String fuelSku,
  @NotNull @Positive Integer quantity
  ) {}
