package com.bidvault.identity.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.model.UserRole;
import com.bidvault.identity.config.I18nConfig;
import com.bidvault.identity.config.SecurityConfig;
import com.bidvault.identity.exception.IdentityErrorCode;
import com.bidvault.identity.model.dto.UserProfileResponse;
import com.bidvault.identity.model.entity.UserStatus;
import com.bidvault.identity.service.AuthService;
import com.bidvault.identity.service.JwtKeyService;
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
@Import({SecurityConfig.class, I18nConfig.class})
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
    void registerWithoutFingerprintReturnsLocalizedAuth001() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .header("Accept-Language", "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@bidvault.io\",\"password\":\"Secret123!\",\"fullName\":\"A\",\"role\":\"BIDDER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("AUTH_001"))
                .andExpect(jsonPath("$.message").value("Thiếu hoặc sai định dạng header X-Device-Fingerprint (1-128 ký tự)"));
    }

    @Test
    void duplicateEmailReturnsLocalizedAuth003() throws Exception {
        when(authService.register(any())).thenThrow(new BidVaultException(IdentityErrorCode.EMAIL_ALREADY_EXISTS));

        mockMvc.perform(post("/api/v1/auth/register")
                        .header(HeaderConstants.DEVICE_FINGERPRINT, "fp-1")
                        .header("Accept-Language", "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@bidvault.io\",\"password\":\"Secret123!\",\"fullName\":\"A\",\"role\":\"BIDDER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("AUTH_003"))
                .andExpect(jsonPath("$.message").value("Email đã được đăng ký"));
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
