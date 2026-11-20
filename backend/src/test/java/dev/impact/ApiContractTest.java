package dev.impact;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:contract",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "debug=false"
        })
@AutoConfigureMockMvc
class ApiContractTest {
    @Autowired MockMvc mvc;

    @Test
    void validatesInputAndUsesProblemDetails() throws Exception {
        mvc.perform(
                        post("/api/repositories/local")
                                .contentType("application/json")
                                .content("{\"name\":\"\",\"path\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").exists());
        mvc.perform(get("/api/repositories?page=-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/repositories?size=201")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/repositories/not-a-uuid")).andExpect(status().isBadRequest());
    }

    @Test
    void preservesNotFoundAndMissingParameterStatuses() throws Exception {
        mvc.perform(get("/api/repositories/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/missing")).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/repositories/upload")).andExpect(status().isBadRequest());
    }
}
