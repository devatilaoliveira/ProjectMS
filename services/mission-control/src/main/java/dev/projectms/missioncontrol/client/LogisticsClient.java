package dev.projectms.missioncontrol.client;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;

import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class LogisticsClient {
  private static final Logger log = LoggerFactory.getLogger(LogisticsClient.class);
  private final RestClient restClient;

  public LogisticsClient(
    RestClient.Builder builder,
    @Value("${projectms.logistics.base-url}") String baseUrl,
    @Value("${projectms.logistics.connect-timeout-ms}") int connectTimeout,
    @Value("${projectms.logistics.read-timeout-ms}") int readTimeout) {
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(connectTimeout);
    factory.setReadTimeout(readTimeout);
    this.restClient = builder.baseUrl(baseUrl).requestFactory(factory).build();
  }

  public Optional<ReservationResult> reserve(Mission mission) {
    try {
      var reply = restClient.put()
        .uri("/internal/reservation-attempts/{attemptId}", mission.preparationAttemptId())
        .contentType(MediaType.APPLICATION_JSON)
        .body(new ReservationRequest(mission.missionId(), "FUEL-UNIT", mission.fuelUnits()))
        .retrieve()
        .body(ReservationReply.class);

      if (reply == null || !mission.preparationAttemptId().equals(reply.attemptId())) {
        return Optional.empty();
      }
      if (reply.status() == ReservationResult.Status.RESERVED
        && reply.reservationId() != null && reply.rejectionReason() == null) {
        return Optional.of(new ReservationResult(
          ReservationResult.Status.RESERVED, reply.reservationId(), null));
      }
      if (reply.status() == ReservationResult.Status.REJECTED
        && reply.reservationId() == null && reply.rejectionReason() != null) {
        return Optional.of(new ReservationResult(
          ReservationResult.Status.REJECTED, null, reply.rejectionReason()));
      }
      return Optional.empty();
    } catch (RestClientException ex) {
      log.atWarn()
        .addKeyValue("missionId", mission.missionId())
        .addKeyValue("preparationAttemptId", mission.preparationAttemptId())
        .setCause(ex)
        .log("Could not confirm Logistics reservation");
      return Optional.empty();
    }
  }

  private record ReservationRequest(UUID missionId, String fuelSku, int quantity) {
  }

  private record ReservationReply(
    @Nullable UUID attemptId,
    ReservationResult.@Nullable Status status,
    @Nullable UUID reservationId,
    @Nullable String rejectionReason) {
  }
}
