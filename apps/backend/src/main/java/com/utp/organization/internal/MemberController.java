package com.utp.organization.internal;

import static com.utp.organization.IdentityProvider.PERSON_NAME;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class MemberController {

    record NewMember(@NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = PERSON_NAME) String firstName, @NotBlank @Pattern(regexp = PERSON_NAME) String lastName,
            @NotNull Role role, boolean allEntities) {
    }

    record MemberChanges(Role role, Boolean allEntities, Boolean alertEmails) {
    }

    /**
     * @param userId       until someone accepts, an identifier of the invitation only
     * @param invitedUntil null for a member; for someone who was invited, name and email are what the administrator typed
     */
    record MemberView(UUID userId, String name, String email, Role role, boolean allEntities,
            boolean alertEmails, Instant invitedUntil) {
    }

    /** What members decide for themselves. */
    record MySettings(@NotNull Boolean alertEmails) {
    }

    private final MemberService service;

    MemberController(MemberService service) {
        this.service = service;
    }

    @GetMapping("/members")
    @PreAuthorize("hasAuthority('members:manage')")
    List<MemberView> all() {
        return service.all();
    }

    @PostMapping("/members")
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    MemberView add(@Valid @RequestBody NewMember member) {
        return service.add(member);
    }

    @PatchMapping("/members/{userId}")
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@PathVariable UUID userId, @RequestBody MemberChanges changes) {
        service.change(userId, changes);
    }

    @GetMapping("/my-settings")
    @PreAuthorize("hasAuthority('alerts:read')")
    MySettings mySettings() {
        return new MySettings(service.wantsAlertEmails());
    }

    @PutMapping("/my-settings")
    @PreAuthorize("hasAuthority('alerts:read')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@Valid @RequestBody MySettings settings) {
        service.setAlertEmails(settings.alertEmails());
    }

    @DeleteMapping("/members/{userId}")
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID userId) {
        service.remove(userId);
    }
}
