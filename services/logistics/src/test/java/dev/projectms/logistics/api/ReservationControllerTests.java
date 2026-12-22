package dev.projectms.logistics.api;

import dev.projectms.logistics.domain.ReservationService;
import dev.projectms.logistics.domain.dto.ReservationResult;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ReservationController.class)
class ReservationControllerTests {
  @Autowired MockMvc mvc;
  @MockitoBean ReservationService reservations;

  private final UUID attemptId = UUID.randomUUID();
  private final UUID missionId = UUID.randomUUID();
  private final String path = "/internal/reservation-attempts/" + attemptId;

  @Test
  void validRequestReturnsReservation() throws Exception {
    UUID reservationId = UUID.randomUUID();
    when(reservations.reserve(attemptId, missionId, "FUEL-UNIT", 10))
      .thenReturn(ReservationResult.reserved(attemptId, reservationId));

    mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body("FUEL-UNIT", 10)))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
      .andExpect(jsonPath("$.status").value("RESERVED"))
      .andExpect(jsonPath("$.reservationId").value(reservationId.toString()));
  }

  @Test
  void businessRejectionRemainsAValidResponse() throws Exception {
    when(reservations.reserve(attemptId, missionId, "FUEL-UNIT", 10))
      .thenReturn(ReservationResult.rejected(attemptId, "Insufficient inventory"));

    mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body("FUEL-UNIT", 10)))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.status").value("REJECTED"))
      .andExpect(jsonPath("$.rejectionReason").value("Insufficient inventory"))
      .andExpect(jsonPath("$.reservationId").doesNotExist());
  }

  @Test
  void invalidRequestsReturn400BeforeCallingService() throws Exception {
    for (String invalidBody : new String[]{
      body("FUEL-UNIT", 0), body("   ", 10), body("x".repeat(65), 10),
      "{\"missionId\":\"" + missionId + "\",\"fuelSku\":\"FUEL-UNIT\"}",
      "{\"fuelSku\":\"FUEL-UNIT\",\"quantity\":10}"}) {
      mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(invalidBody))
        .andExpect(status().isBadRequest());
    }
    mvc.perform(put("/internal/reservation-attempts/invalid")
        .contentType(MediaType.APPLICATION_JSON).content(body("FUEL-UNIT", 10)))
      .andExpect(status().isBadRequest());
    verifyNoInteractions(reservations);
  }

  @Test
  void conflictingAttemptReturns409() throws Exception {
    when(reservations.reserve(attemptId, missionId, "FUEL-UNIT", 10))
      .thenThrow(new ReservationService.AttemptConflictException());

    mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body("FUEL-UNIT", 10)))
      .andExpect(status().isConflict());
  }

  private String body(String sku, int quantity) {
    return """
      {"missionId":"%s","fuelSku":"%s","quantity":%d}
      """.formatted(missionId, sku, quantity);
  }
}
