package com.pages.repository;

import com.pages.model.AppUser;
import com.pages.model.ListingOrderItem;
import com.pages.model.ServiceCharge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;

@Repository
public interface ServiceChargeRepo extends JpaRepository<ServiceCharge,Long> {

    Optional<ServiceCharge> findByListingOrderItem(ListingOrderItem orderItem);
    Optional<ServiceCharge> findByBuyer(AppUser buyer);
    boolean existsByListingOrderItemAndGrossAmountGreaterThan(
            ListingOrderItem item,
            BigDecimal amount
    );

    boolean existsByListingOrderItemAndGrossAmountLessThan(
            ListingOrderItem item,
            BigDecimal amount
    );

    Optional<ServiceCharge>
    findFirstByListingOrderItemAndGrossAmountGreaterThanOrderByIdAsc(
            ListingOrderItem item,
            BigDecimal amount
    );

}
