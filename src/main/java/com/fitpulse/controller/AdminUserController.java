package com.fitpulse.controller;

import com.fitpulse.exception.FitPulseException;
import com.fitpulse.model.dto.RoleChangeRequest;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.service.AdminUserService;
import com.fitpulse.service.UserService;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.UUID;

@Controller
@RequestMapping("/admin/users")
public class AdminUserController {
    private final UserService userService;
    private final AdminUserService adminUsers;

    public AdminUserController(UserService userService, AdminUserService adminUsers) {
        this.userService = userService;
        this.adminUsers = adminUsers;
    }

    // Opening the section clears its part of the admin red dot (absent in web-layer slice tests).
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<com.fitpulse.service.AdminNotifications> notifications;

    @GetMapping
    public String all(@RequestParam(required = false) String q,
                      @RequestParam(required = false) String status,
                      @RequestParam(defaultValue = "0") int page,
                      Model model) {
        var seen = notifications.getIfAvailable();
        if (seen != null) seen.markSeen(com.fitpulse.model.entity.AdminSectionSeen.Section.USERS);
        String filter = "active".equals(status) || "blocked".equals(status) ? status : "all";
        model.addAttribute("users", adminUsers.search(q, filter, page));
        model.addAttribute("q", q == null ? "" : q.strip());
        model.addAttribute("status", filter);
        model.addAttribute("blockedCount", adminUsers.blockedCount());
        model.addAttribute("auditLog", adminUsers.recentActions());
        model.addAttribute("roles", UserRole.values());
        model.addAttribute("reasonLimit", AdminUserService.REASON_LIMIT);
        return "admin/users";
    }

    @PostMapping("/{id}/role")
    public String changeRole(@PathVariable String id,
                             @Valid @ModelAttribute RoleChangeRequest roleChangeRequest,
                             BindingResult bindingResult,
                             RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("error", "Ролята трябва да бъде потребител или администратор.");
            return "redirect:/admin/users";
        }
        return run(id, redirectAttributes, "Ролята на потребителя е променена успешно.",
                user -> userService.changeRole(user, roleChangeRequest.getRole()));
    }

    @PostMapping("/{id}/hide-profile")
    public String hideProfile(@PathVariable String id, RedirectAttributes redirectAttributes) {
        return run(id, redirectAttributes, "Публичният профил е скрит.", adminUsers::hideProfile);
    }

    @PostMapping("/{id}/block")
    public String block(@PathVariable String id, @RequestParam(required = false) String reason,
                        RedirectAttributes redirectAttributes) {
        return run(id, redirectAttributes, "Потребителят е блокиран. Активните му сесии са прекратени.",
                user -> adminUsers.block(user, reason));
    }

    @PostMapping("/{id}/unblock")
    public String unblock(@PathVariable String id, RedirectAttributes redirectAttributes) {
        return run(id, redirectAttributes, "Потребителят е разблокиран.", adminUsers::unblock);
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable String id, @RequestParam(required = false) String confirmUsername,
                         RedirectAttributes redirectAttributes) {
        return run(id, redirectAttributes, "Потребителят и личните му данни са изтрити окончателно.",
                user -> adminUsers.delete(user, confirmUsername));
    }

    private String run(String id, RedirectAttributes redirectAttributes, String success,
                       java.util.function.Consumer<UUID> action) {
        UUID user;
        try {
            user = UUID.fromString(id);
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", "Невалиден идентификатор на потребител.");
            return "redirect:/admin/users";
        }
        try {
            action.accept(user);
            redirectAttributes.addFlashAttribute("success", success);
        } catch (FitPulseException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/admin/users";
    }
}
