package com.metromind.api;

import com.metromind.sim.SimulationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Every bad request to {@code /api} answers {@code {"error": ...}} in API terms, without internal class names. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("standalone")
class ApiErrorContractTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    SimulationService simulation;

    @Test
    void namesTheQueryParameterThatBrokeAConstraint() throws Exception {
        mvc.perform(get("/api/incidents").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("limit: must be greater than or equal to 1"));
    }

    @Test
    void rejectsANonFiniteQueryNumberThroughItsConstraint() throws Exception {
        mvc.perform(get("/api/stations/R1/departures").param("horizonSeconds", "NaN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("horizonSeconds: ")));
    }

    @Test
    void saysANumberWasExpectedInsteadOfEchoingTheParser() throws Exception {
        mvc.perform(get("/api/incidents").param("limit", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Parameter 'limit' must be a number"));
    }

    @Test
    void listsTheAllowedValuesOfAnEnumWithoutLeakingItsClass() throws Exception {
        mvc.perform(post("/api/analysis/benchmark").param("kinds", "DELAY,METEOR"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(allOf(
                        containsString("Parameter 'kinds' must be one of DELAY, BREAKDOWN"),
                        not(containsString("com.metromind")))));
        mvc.perform(post("/api/analysis/benchmark").param("metric", "FASTEST"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("WAIT_PER_BOARDING")));
    }

    @Test
    void namesAMissingParameter() throws Exception {
        mvc.perform(get("/api/stations/nearest").param("lat", "40.4"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Parameter 'lon' is required"));
    }

    @Test
    void namesTheBodyFieldThatBrokeAConstraint() throws Exception {
        mvc.perform(post("/api/incidents/delay").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trainId\": \"\", \"seconds\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "seconds: must be greater than or equal to 1; trainId: must not be blank"));
    }

    @Test
    void answersMalformedJsonWithoutJacksonInternals() throws Exception {
        mvc.perform(post("/api/incidents/delay").contentType(MediaType.APPLICATION_JSON).content("{\"trainId\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "Request body is missing or is not valid JSON for this endpoint"));
        mvc.perform(post("/api/incidents/delay").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trainId\": \"RED-1\", \"seconds\": \"soon\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(not(containsString("java."))));
    }

    @Test
    void keepsDomainMessagesFromTheEngine() throws Exception {
        mvc.perform(post("/api/incidents/delay").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trainId\": \"GHOST-9\", \"seconds\": 60}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Unknown train GHOST-9"));
        mvc.perform(get("/api/stations/nearest").param("lat", "999").param("lon", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("not a valid WGS84")));
    }

    @Test
    void anEmptyStrategyBodyNoLongerResetsTheStrategy() throws Exception {
        simulation.setStrategy("BALANCED");
        try {
            mvc.perform(put("/api/strategy").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("strategy: must not be blank"));
            simulation.tick();
            assertThat(simulation.snapshot().strategy()).isEqualTo("BALANCED");
        } finally {
            simulation.setStrategy("NO_CONTROL");
        }
    }

    @Test
    void rejectsANonFiniteReplayTime() throws Exception {
        simulation.tick();
        for (String at : new String[]{"NaN", "Infinity", "-Infinity"}) {
            mvc.perform(get("/api/replay").param("at", at))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("at must be a finite simulated time in seconds"));
        }
    }

    @Test
    void keepsTheStatusOfSpringsOwnHttpErrors() throws Exception {
        mvc.perform(post("/api/incidents/delay").contentType(MediaType.TEXT_PLAIN).content("RED-1"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value(containsString("text/plain")));
    }
}
