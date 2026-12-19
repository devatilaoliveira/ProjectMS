package dev.projectms.missioncontrol.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record MissionRequest(
  @NotBlank @Size(max = 150) String missionName,
  @NotNull @Positive Integer fuelUnits) {}
