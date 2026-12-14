package com.pages.repository;

import com.pages.enums.VipStatus;
import com.pages.model.VipMembership;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface VipMembershipRepo
        extends JpaRepository<VipMembership, Long> {

    Optional<VipMembership> findByUserId(Long userId);

    boolean existsByUserId(Long userId);


    List<VipMembership> findAllByStatus(VipStatus status);
}
