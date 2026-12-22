package dev.projectms.missioncontrol.api;

import dev.projectms.missioncontrol.domain.Mission;
import dev.projectms.missioncontrol.domain.MissionService;
import dev.projectms.missioncontrol.domain.dto.ReservationResult;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MissionController.class)
class MissionControllerTests {
  private static final String KEY = "mission-key";
  private static final String BODY = """
    {"missionName":"Lunar Survey","fuelUnits":10}
    """;

  @Autowired MockMvc mvc;
  @MockitoBean MissionService missions;

  private final UUID missionId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();

  @Test
  void confirmedMissionReturns201AndLocation() throws Exception {
    UUID reservationId = UUID.randomUUID();
    var result = new ReservationResult(ReservationResult.Status.RESERVED, reservationId, null);
    var mission = new Mission(missionId, attemptId, "Lunar Survey", 10, Mission.Status.RESOURCES_RESERVED, result);
    when(missions.createOrResume(KEY, "Lunar Survey", 10)).thenReturn(mission);

    mvc.perform(post("/missions").header("Idempotency-Key", KEY)
        .contentType(MediaType.APPLICATION_JSON).content(BODY))
      .andExpect(status().isCreated())
      .andExpect(header().string("Location", "/missions/" + missionId))
      .andExpect(jsonPath("$.status").value("RESOURCES_RESERVED"))
      .andExpect(jsonPath("$.reservationResult.reservationId").value(reservationId.toString()));
  }

  @Test
  void pendingMissionReturns202AndCanBeLookedUp() throws Exception {
    var mission = new Mission(missionId, attemptId, "Lunar Survey", 10,
      Mission.Status.PENDING_RECONCILIATION, null);
    when(missions.createOrResume(KEY, "Lunar Survey", 10)).thenReturn(mission);
    when(missions.findById(missionId)).thenReturn(Optional.of(mission));

    mvc.perform(post("/missions").header("Idempotency-Key", KEY)
        .contentType(MediaType.APPLICATION_JSON).content(BODY))
      .andExpect(status().isAccepted())
      .andExpect(header().string("Location", "/missions/" + missionId))
      .andExpect(jsonPath("$.status").value("PENDING_RECONCILIATION"));

    mvc.perform(get("/missions/{missionId}", missionId))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.missionId").value(missionId.toString()))
      .andExpect(jsonPath("$.preparationAttemptId").value(attemptId.toString()));
  }

  @Test
  void invalidIdempotencyHeadersReturn400BeforeCallingService() throws Exception {
    mvc.perform(post("/missions").contentType(MediaType.APPLICATION_JSON).content(BODY))
      .andExpect(status().isBadRequest());
    for (String invalidKey : new String[]{"", "   ", "x".repeat(256)}) {
      mvc.perform(post("/missions").header("Idempotency-Key", invalidKey)
          .contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(missions);
  }

  @Test
  void invalidRequestBodiesReturn400BeforeCallingService() throws Exception {
    for (String body : new String[]{
      "{\"missionName\":\"Lunar Survey\"}",
      "{\"missionName\":\"Lunar Survey\",\"fuelUnits\":0}",
      "{\"missionName\":\"   \",\"fuelUnits\":10}",
      "{\"missionName\":\"" + "x".repeat(151) + "\",\"fuelUnits\":10}"}) {
      mvc.perform(post("/missions").header("Idempotency-Key", KEY)
          .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(missions);
  }

  @Test
  void conflictingKeyReturns409() throws Exception {
    when(missions.createOrResume(KEY, "Lunar Survey", 10))
      .thenThrow(new MissionService.IdempotencyConflictException());

    mvc.perform(post("/missions").header("Idempotency-Key", KEY)
        .contentType(MediaType.APPLICATION_JSON).content(BODY))
      .andExpect(status().isConflict());
  }

  @Test
  void nonexistentMissionReturns404() throws Exception {
    when(missions.findById(missionId)).thenReturn(Optional.empty());

    mvc.perform(get("/missions/{missionId}", missionId))
      .andExpect(status().isNotFound());
  }
}
