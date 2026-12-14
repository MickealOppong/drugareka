package com.pages.repository;

import com.pages.enums.DeliveryOption;
import com.pages.enums.ItemSize;
import com.pages.enums.ShippingMethod;
import com.pages.util.ShippingOption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ShippingOptionRepo extends JpaRepository<ShippingOption, Long> {

    boolean existsByItemSizeAndDeliveryOptionAndActiveTrue(
            ItemSize itemSize,
            DeliveryOption deliveryOption
    );

    boolean existsByItemSizeAndDeliveryOptionAndActiveTrueAndIdNot(
            ItemSize itemSize,
            DeliveryOption deliveryOption,
            Long id
    );
    Optional<ShippingOption> findByItemSizeAndActiveTrue(ItemSize itemSize);
    Optional<ShippingOption> findByItemSizeAndDeliveryOptionAndShippingMethodAndActiveTrue(ItemSize itemSize, DeliveryOption deliveryOption, ShippingMethod shippingMethod);
    Optional<ShippingOption> findByItemSizeAndDeliveryOptionAndActiveTrue(ItemSize itemSize, DeliveryOption deliveryOption);
}
