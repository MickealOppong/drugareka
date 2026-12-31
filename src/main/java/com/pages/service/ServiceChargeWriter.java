package com.pages.service;

import com.pages.model.ServiceCharge;
import com.pages.repository.ServiceChargeRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServiceChargeWriter {

    private final ServiceChargeRepo serviceChargeRepo;

    public ServiceChargeWriter(ServiceChargeRepo serviceChargeRepo) {
        this.serviceChargeRepo = serviceChargeRepo;
    }

    @Transactional
    public ServiceCharge save(ServiceCharge charge) {
        return serviceChargeRepo.saveAndFlush(charge);
    }
}