package com.utp.organization.internal;

import java.util.List;

import com.utp.organization.Role;
import org.springframework.data.jpa.repository.JpaRepository;

interface MemberRepository extends JpaRepository<Member, Member.Key> {

    List<Member> findByRole(Role role);
}
