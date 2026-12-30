package com.pages.repository;

import com.pages.enums.InventoryStatus;
import com.pages.enums.OrderItemStatus;
import com.pages.enums.OrderStatus;
import com.pages.enums.ReceiptConfirmationStatus;
import com.pages.model.ListingOrderItem;
import com.pages.model.SellerProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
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
public interface ListingOrderItemRepo extends JpaRepository<ListingOrderItem,Long>, JpaSpecificationExecutor<ListingOrderItem> {

    List<ListingOrderItem> findByListingOrderId(Long orderId);
    Page<ListingOrderItem> findBySellerId(Long sellerId, Specification<ListingOrderItem> specification,Pageable pageable);
    Long countBySellerAndInventoryItemStatus(SellerProfile seller, InventoryStatus inventoryStatus);
    Long countBySellerIdAndListingOrderOrderStatus(Long userId, OrderStatus orderStatus);
    Long countBySellerId(Long userId);
    Optional<ListingOrderItem> findFirstBySellerIdAndInventoryItemStatusOrderByCreatedAtDesc(Long sellerId, InventoryStatus inventoryStatus);

    List<ListingOrderItem>  findByReceiptConfirmationStatusAndOrderItemStatus(ReceiptConfirmationStatus receiptConfirmationStatus, OrderItemStatus orderItemStatus);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT i
    FROM ListingOrderItem i
    WHERE i.receiptConfirmationStatus = :pendingStatus
      AND i.receiptConfirmationTokenExpiresAt IS NOT NULL
      AND i.receiptConfirmationTokenExpiresAt <= :now
      AND i.orderItemStatus = :paidStatus
      AND EXISTS (
          SELECT s
          FROM SellerShipment s
          WHERE s.listingOrderItem = i
            AND s.shipmentStatus = com.pages.enums.ShipmentStatus.DELIVERED
      )
    """)
    List<ListingOrderItem> findAllUnconfirmedPaidItemsForUpdate(
            @Param("now") Instant now,
            @Param("paidStatus") OrderItemStatus paidStatus,
            @Param("pendingStatus") ReceiptConfirmationStatus pendingStatus
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT i
    FROM ListingOrderItem i
    WHERE i.receiptConfirmationStatus = :pendingStatus
      AND i.receiptConfirmationTokenExpiresAt IS NOT NULL
      AND i.receiptConfirmationTokenExpiresAt <= :now
      AND i.orderItemStatus = :paidStatus
      AND EXISTS (
          SELECT s
          FROM SellerShipment s
          WHERE s.listingOrderItem = i
            AND s.shipmentStatus =
                com.pages.enums.ShipmentStatus.REJECTED
      )
      AND NOT EXISTS (
          SELECT d
          FROM OrderDispute d
          WHERE d.listingOrderItem = i
      )
    """)
    List<ListingOrderItem> findAllExpiredRejectedItemsForRefund(
            @Param("now") Instant now,
            @Param("paidStatus") OrderItemStatus paidStatus,
            @Param("pendingStatus") ReceiptConfirmationStatus pendingStatus
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("""
       SELECT o
       FROM ListingOrderItem o
       WHERE o.receiptConfirmationToken = :token
       """)
    Optional<ListingOrderItem> findByReceiptConfirmationTokenForUpdate(String token);

    Optional<ListingOrderItem> findByReceiptConfirmationToken(String token);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT item FROM ListingOrderItem item
        WHERE item.orderItemStatus = :status
        AND item.receiptConfirmationTokenExpiresAt < :now
        AND item.receiptConfirmedAt IS NULL
    """)
    List<ListingOrderItem> findAllPaidAndExpiredReceiptTokensForUpdate(@Param("now") Instant now,@Param("status") OrderItemStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT item FROM ListingOrderItem item
    WHERE item.orderItemStatus = :status
    AND item.receiptConfirmationTokenExpiresAt > :now
    AND item.receiptConfirmationTokenExpiresAt <= :expiresIn12Hours
    AND item.receiptConfirmedAt IS NULL
    AND item.receiptConfirmationReminderSentAt IS NULL
    AND item.receiptConfirmationToken IS NOT NULL
    """)
    List<ListingOrderItem> findAllPendingReceiptConfirmationRemindersForUpdate(
            @Param("now") Instant now,
            @Param("expiresIn12Hours") Instant expiresIn12Hours,
            @Param("status") OrderItemStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("""
       SELECT o
       FROM ListingOrderItem o
       WHERE o.id = :orderId
       """)
    Optional<ListingOrderItem> findByIdForUpdate(
            @Param("orderId") Long orderId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("""
       SELECT o
       FROM ListingOrderItem o
       WHERE o.orderItemStatus = :status
       """)
   List<ListingOrderItem> findAllByOrderStatusForUpdate(OrderItemStatus status);
}
