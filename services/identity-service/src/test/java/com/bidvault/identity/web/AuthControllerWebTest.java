package com.bidvault.identity.web;

import com.bidvault.common.web.HeaderConstants;
import com.bidvault.common.web.UserRole;
import com.bidvault.identity.config.SecurityConfig;
import com.bidvault.identity.domain.UserStatus;
import com.bidvault.identity.service.AuthService;
import com.bidvault.identity.service.JwtKeyService;
import com.bidvault.identity.web.AuthDtos.UserProfileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, AdminUserController.class, JwksController.class})
@Import(SecurityConfig.class)
class AuthControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private JwtKeyService jwtKeyService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void registerWithoutFingerprintReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@bidvault.io\",\"password\":\"Secret123!\",\"fullName\":\"A\",\"role\":\"BIDDER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_DEVICE_FINGERPRINT"));
    }

    @Test
    void adminStatusEndpointRequiresAdminRole() throws Exception {
        UUID targetId = UUID.randomUUID();

        Jwt bidderJwt = Jwt.withTokenValue("t1")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .claim("role", "BIDDER")
                .build();

        mockMvc.perform(patch("/api/v1/admin/users/{id}/status", targetId)
                        .with(jwt().jwt(bidderJwt).authorities(() -> "ROLE_BIDDER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"LOCKED\",\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());

        when(authService.updateUserStatus(eq(targetId), any()))
                .thenReturn(new UserProfileResponse(targetId, "u@bidvault.io", "User", UserRole.BIDDER, UserStatus.LOCKED, Instant.now()));

        Jwt adminJwt = Jwt.withTokenValue("t2")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .claim("role", "ADMIN")
                .build();

        mockMvc.perform(patch("/api/v1/admin/users/{id}/status", targetId)
                        .with(jwt().jwt(adminJwt).authorities(() -> "ROLE_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"LOCKED\",\"reason\":\"test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"));
    }
}
