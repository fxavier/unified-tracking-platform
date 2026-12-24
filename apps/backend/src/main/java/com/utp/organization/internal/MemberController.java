package com.utp.organization.internal;

import java.util.List;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/members")
class MemberController {

    record NewMember(@NotBlank @Email String email, @NotBlank String firstName, @NotBlank String lastName,
            @NotNull Role role, boolean allEntities) {
    }

    record MemberChanges(Role role, Boolean allEntities) {
    }

    record MemberView(UUID userId, String name, String email, Role role, boolean allEntities) {
    }

    private final MemberService service;

    MemberController(MemberService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('members:manage')")
    List<MemberView> all() {
        return service.all();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    MemberView add(@Valid @RequestBody NewMember member) {
        return service.add(member);
    }

    @PatchMapping("/{userId}")
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@PathVariable UUID userId, @RequestBody MemberChanges changes) {
        service.change(userId, changes);
    }

    @DeleteMapping("/{userId}")
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID userId) {
        service.remove(userId);
    }
}
