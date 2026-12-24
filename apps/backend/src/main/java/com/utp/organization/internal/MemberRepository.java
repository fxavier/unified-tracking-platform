package com.utp.organization.internal;

import org.springframework.data.jpa.repository.JpaRepository;

interface MemberRepository extends JpaRepository<Member, Member.Key> {
}
