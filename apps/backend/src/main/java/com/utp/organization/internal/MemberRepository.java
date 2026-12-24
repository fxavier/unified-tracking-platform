package com.utp.organization.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.utp.organization.Role;
import org.springframework.data.jpa.repository.JpaRepository;

interface MemberRepository extends JpaRepository<Member, Member.Key> {

    /** Without those who are only invited. */
    List<Member> findByRoleAndInvitedUntilIsNull(Role role);

    long countByInvitedUntilIsNull();

    List<Member> findByInvitedUntilIsNotNull();

    Optional<Member> findByInvitedPersonId(UUID personId);
}
