package com.pages.repository;

import com.pages.enums.ShipmentStatus;
import com.pages.model.ListingOrder;
import com.pages.model.SellerProfile;
import com.pages.model.SellerShipment;
import com.pages.model.SellerShipmentToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface SellerShipmentRepo extends JpaRepository<SellerShipment,Long>, JpaSpecificationExecutor<SellerShipment> {

    List<SellerShipment> findBySellerAndListingOrderItemListingOrder(SellerProfile seller, ListingOrder order);

    Page<SellerShipment> findBySeller(SellerProfile sellerProfile, Pageable pageable);
    List<SellerShipment> findBySellerShipmentTokenToken(String token);

    List<SellerShipment> findBySellerShipmentToken(SellerShipmentToken token);
    List<SellerShipment> findBySeller(SellerProfile sellerProfile);
    Optional<SellerShipment> findByListingOrderItemId(Long id);
    Optional<SellerShipment> findFirstBySellerIdOrderByCreatedAtDesc(Long sellerId);
    Optional<SellerShipment> findByListingOrderItemListingOrderOrderNumber(String orderNumber);
    List<SellerShipment> findBySellerShipmentTokenAndShipmentStatus(SellerShipmentToken token,ShipmentStatus shipmentStatus);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT s
    FROM SellerShipment s
    JOIN s.sellerShipmentToken t
    WHERE t.shipmentConfirmationStatus IS NULL
    AND t.receiptConfirmationReminderSentAt IS NULL
    AND t.expiresAt > :now
    AND t.expiresAt <= :expiresIn12Hours
    """)
    List<SellerShipment> findAllUnconfirmedShipmentForUpdate(
            @Param("now") Instant now,
            @Param("expiresIn12Hours") Instant expiresIn12Hours
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT s
    FROM SellerShipment s
    JOIN s.sellerShipmentToken t
    WHERE t.shipmentConfirmationStatus IS NULL
    AND t.expiresAt <= :now
    """)
    List<SellerShipment> findAllExpiredUnconfirmedShipmentForUpdate(
            @Param("now") Instant now
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT s
    FROM SellerShipment s
    JOIN s.listingOrderItem i
    WHERE s.shipmentStatus = com.pages.enums.ShipmentStatus.REJECTED
      AND i.receiptConfirmationStatus =
          com.pages.enums.ReceiptConfirmationStatus.PENDING
      AND i.receiptConfirmationTokenExpiresAt IS NOT NULL
      AND i.receiptConfirmationTokenExpiresAt <= :now
      AND i.orderItemStatus = com.pages.enums.OrderItemStatus.PAID
      AND NOT EXISTS (
          SELECT d
          FROM OrderDispute d
          WHERE d.listingOrderItem = i
      )
    """)
    List<SellerShipment> findAllExpiredRejectedShipmentsForUpdate(
            @Param("now") Instant now
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT s
    FROM SellerShipment s
    WHERE s.id = :shipmentId
""")
    Optional<SellerShipment> findByIdForUpdate(
            @Param("shipmentId") Long shipmentId
    );
}
