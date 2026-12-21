package dev.projectms.missioncontrol.domain;

import dev.projectms.missioncontrol.client.LogisticsClient;
import dev.projectms.missioncontrol.persistence.MissionRepository;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class MissionService {
  private static final Logger log = LoggerFactory.getLogger(MissionService.class);
  private final MissionRepository missions;
  private final LogisticsClient logistics;

  public MissionService(MissionRepository missions, LogisticsClient logistics) {
    this.missions = missions;
    this.logistics = logistics;
  }

  public Mission createOrResume(String key, String missionName, int fuelUnits) {
    Mission mission = missions.createOrLoad(key, missionName, fuelUnits);

    if (!mission.missionName().equals(missionName) || mission.fuelUnits() != fuelUnits) {
      throw new IdempotencyConflictException();
    }
    if (!mission.pending()) {
      return mission;
    }

    log.atInfo()
      .addKeyValue("missionId", mission.missionId())
      .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
      .log("Preparing mission");

    var result = logistics.reserve(mission);
    if (result.isPresent()) {
      return missions.recordResult(mission.missionId(), result.get());
    }
    return missions.markPendingReconciliation(mission.missionId());
  }

  public Optional<Mission> findById(UUID missionId) {
    return missions.findById(missionId);
  }

  public static final class IdempotencyConflictException extends RuntimeException {}
}
