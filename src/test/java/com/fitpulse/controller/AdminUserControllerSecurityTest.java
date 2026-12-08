package com.fitpulse.controller;

import com.fitpulse.config.SecurityConfig;
import com.fitpulse.exception.FitPulseException;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

@WebMvcTest(AdminUserController.class)
@Import({SecurityConfig.class, com.fitpulse.config.UiText.class})
class AdminUserControllerSecurityTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private com.fitpulse.service.SupportRateLimiter supportRateLimiter;

    @MockitoBean
    private com.fitpulse.config.AuthReturnNavigation authReturnNavigation;

    @MockitoBean
    private com.fitpulse.service.GymDirectoryService gymDirectoryService;

    @MockitoBean
    private com.fitpulse.service.SupportService supportService;

    @MockitoBean(name = "googleLogin")
    private com.fitpulse.config.GoogleLogin googleLogin;

    @MockitoBean(name = "profilePhotos")
    private com.fitpulse.service.ProfilePhotos profilePhotos;

    @org.junit.jupiter.api.BeforeEach
    void redirectGuestsToLogin() throws Exception {
        org.mockito.Mockito.doAnswer(call -> {
            call.<jakarta.servlet.http.HttpServletResponse>getArgument(1).sendRedirect("http://localhost/login");
            return null;
        }).when(authReturnNavigation).beginAuthentication(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @MockitoBean(name = "userServiceImpl")
    private UserService userService;

    @MockitoBean
    private com.fitpulse.service.AdminUserService adminUserService;

    @Test
    void adminCanAccessUserManagementPage() throws Exception {
        when(adminUserService.search(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(org.springframework.data.domain.Page.empty());

        mockMvc.perform(get("/admin/users").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/users"));
    }

    @Test
    void memberReceivesForbiddenAccess() throws Exception {
        mockMvc.perform(get("/admin/users").with(user("member").roles("MEMBER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void memberCannotUseAnyUserAdministrationAction() throws Exception {
        UUID id = UUID.randomUUID();
        for (String action : List.of("block", "unblock", "delete", "hide-profile", "role")) {
            mockMvc.perform(post("/admin/users/{id}/" + action, id).with(user("member").roles("MEMBER")).with(csrf())
                            .param("reason", "x").param("confirmUsername", "x").param("role", "ADMIN"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/admin").with(user("member").roles("MEMBER"))).andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(adminUserService);
    }

    @Test
    void hideProfileButtonPostsToAWorkingAddress() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(post("/admin/users/{id}/hide-profile", id).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "Публичният профил е скрит."));
        verify(adminUserService).hideProfile(id);
    }

    @Test
    void blockUnblockAndDeleteReachTheService() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(post("/admin/users/{id}/block", id).with(user("admin").roles("ADMIN")).with(csrf()).param("reason", "Спам"))
                .andExpect(redirectedUrl("/admin/users"));
        verify(adminUserService).block(id, "Спам");
        mockMvc.perform(post("/admin/users/{id}/unblock", id).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/admin/users"));
        verify(adminUserService).unblock(id);
        doThrow(new FitPulseException("За потвърждение въведете точно потребителското име."))
                .when(adminUserService).delete(id, "wrong");
        mockMvc.perform(post("/admin/users/{id}/delete", id).with(user("admin").roles("ADMIN")).with(csrf()).param("confirmUsername", "wrong"))
                .andExpect(flash().attribute("error", "За потвърждение въведете точно потребителското име."));
    }

    @Test
    void adminCanChangeAnotherUsersRole() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(post("/admin/users/{id}/role", userId)
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .param("role", "ADMIN"))
                .andExpect(status().is3xxRedirection());

        verify(userService).changeRole(userId, UserRole.ADMIN);
    }

    @Test
    void missingRoleIsRejectedBeforeCallingService() throws Exception {
        mockMvc.perform(post("/admin/users/{id}/role", UUID.randomUUID())
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("error", "Ролята трябва да бъде потребител или администратор."));
        verify(userService, never()).changeRole(any(), any());
    }

    @Test
    void malformedUserIdProducesSafeFlashError() throws Exception {
        mockMvc.perform(post("/admin/users/{id}/role", "not-a-uuid")
                        .with(user("admin").roles("ADMIN")).with(csrf()).param("role", "MEMBER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "Невалиден идентификатор на потребител."));
    }

    @Test
    void roleBusinessRuleFailureIsReportedToAdmin() throws Exception {
        UUID id = UUID.randomUUID();
        doThrow(new FitPulseException("You cannot remove your own ADMIN role"))
                .when(userService).changeRole(id, UserRole.MEMBER);
        mockMvc.perform(post("/admin/users/{id}/role", id)
                        .with(user("admin").roles("ADMIN")).with(csrf()).param("role", "MEMBER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "You cannot remove your own ADMIN role"));
    }
}
