package com.utp.organization.internal;

import java.util.List;

import com.utp.organization.Role;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface MemberRepository extends JpaRepository<Member, Member.Key> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Member> findByRole(Role role);
}
