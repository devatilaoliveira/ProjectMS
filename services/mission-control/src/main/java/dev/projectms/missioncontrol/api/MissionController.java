package dev.projectms.missioncontrol.api;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.MissionRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MissionController {
  private final MissionService missions;

  public MissionController(MissionService missions) {
    this.missions = missions;
  }

  @PostMapping("/missions")
  public ResponseEntity<Mission> create(
    @RequestHeader("Idempotency-Key")
    @NotBlank
    @Size(max = 255) String key,
    @Valid @RequestBody MissionRequest request) {
    Mission mission = missions.createOrResume(key, request.missionName(), request.fuelUnits());
    URI location = URI.create("/missions/" + mission.missionId());

    if (mission.pending()) {
      return ResponseEntity.accepted().location(location).body(mission);
    }
    return ResponseEntity.created(location).body(mission);
  }

  @GetMapping("/missions/{missionId}")
  public Mission get(@PathVariable("missionId") UUID missionId) {
    return missions.findById(missionId)
      .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  @ExceptionHandler(MissionService.IdempotencyConflictException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  public void idempotencyConflict() {}
}
