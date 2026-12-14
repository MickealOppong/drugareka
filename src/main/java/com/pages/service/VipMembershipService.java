package com.pages.service;

import com.pages.dto.VipMemberDto;
import com.pages.model.AppUser;
import com.pages.model.VipMembership;
import com.pages.repository.VipMembershipRepo;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class VipMembershipService {


    private final VipMembershipRepo vipMembershipRepo;


    @Transactional
    public VipMembership findOrCreate(AppUser user) {

        return vipMembershipRepo
                .findByUserId(user.getId())
                .orElseGet(() -> {

                    VipMembership membership = new VipMembership();
                    membership.setUser(user);

                    return vipMembershipRepo.save(membership);
                });
    }


    public boolean existMember(Long id) {

        return vipMembershipRepo.existsByUserId(id);
    }


    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<VipMemberDto> getAllMembers(){
        return vipMembershipRepo.findAll().stream()
                .map( vipMembership -> {
                    return new VipMemberDto(
                            vipMembership.getUser().getId(),
                            vipMembership.getUser().getFirstName(),
                            vipMembership.getUser().getLastName(),
                            vipMembership.getUser().getUsername());
                }).toList();
    }

}
