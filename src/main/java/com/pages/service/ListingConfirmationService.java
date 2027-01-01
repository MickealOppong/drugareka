
package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.AuditEventCommand;
import com.pages.enums.AuditSource;
import com.pages.enums.InventoryStatus;
import com.pages.enums.ListingStatus;
import com.pages.model.ListingTransaction;
import com.pages.repository.ListingTransactionRepo;
import com.pages.util.UtilService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ListingConfirmationService {

    private static final int RESPONSE_WINDOW_HOURS = 24;

    private static final AuditActor SYSTEM_ACTOR =
            new AuditActor("SYSTEM", "SYSTEM");

    private final ListingTransactionRepo listingTransactionRepo;
    private final EmailNotificationService emailNotificationService;
    private final BusinessAuditService businessAuditService;

    @Value("${app.frontend-url}")
    private String baseUrl;

    @Value("${app.listing.confirmation-interval}")
    private static int LISTING_AGE_DAYS;



    /**
     * Seller confirms that the item is still available.
     */
    public boolean confirm(String token) {

        Optional<ListingTransaction> result =
                listingTransactionRepo.findByConfirmationToken(token);

        if (result.isEmpty()) {
            log.warn("Availability confirmation token not found.");
            return false;
        }

        ListingTransaction listing = result.get();

        if (listing.getConfirmationStatus() != null
                && listing.getConfirmationStatus().equalsIgnoreCase("CONFIRMED")) {
            return true;
        }

        if (isTokenExpired(listing)) {
            expireConfirmation(listing);
            return false;
        }

        if (listing.getInventory().getStatus() != InventoryStatus.AVAILABLE) {
            return false;
        }

        ListingStatus previousListingStatus = listing.getListingStatus();
        String previousConfirmationStatus = listing.getConfirmationStatus();

        listing.setListingStatus(ListingStatus.PUBLISHED);
        listing.setConfirmationStatus("CONFIRMED");

        ListingTransaction savedListing = listingTransactionRepo.save(listing);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("listingId", savedListing.getId());
        metadata.put("inventoryItemId", savedListing.getInventory().getId());
        metadata.put("previousConfirmationStatus", previousConfirmationStatus);
        metadata.put("newConfirmationStatus", "CONFIRMED");
        metadata.put("inventoryStatus", savedListing.getInventory().getStatus().name());

        recordListingAudit(
                savedListing,
                "LISTING_AVAILABILITY_CONFIRMED",
                previousListingStatus != null ? previousListingStatus.name() : null,
                ListingStatus.PUBLISHED.name(),
                AuditSource.API,
                "Seller confirmed that the listing is still available",
                metadata,
                getSellerActor(savedListing)
        );

        log.info("Listing {} confirmed as available.", savedListing.getId());

        return true;
    }

    /**
     * Seller confirms that the item has already been sold.
     */
    public boolean markAsSold(String token) {

        Optional<ListingTransaction> result =
                listingTransactionRepo.findByConfirmationToken(token);

        if (result.isEmpty()) {
            log.warn("Availability confirmation token not found.");
            return false;
        }

        ListingTransaction listing = result.get();

        if (listing.getConfirmationStatus() != null
                && listing.getConfirmationStatus().equalsIgnoreCase("SOLD")) {
            return true;
        }

        if (isTokenExpired(listing)) {
            expireConfirmation(listing);
            return false;
        }

        ListingStatus previousListingStatus = listing.getListingStatus();
        String previousConfirmationStatus = listing.getConfirmationStatus();

        listing.setListingStatus(ListingStatus.DRAFT);
        listing.setConfirmationStatus("SOLD");

        ListingTransaction savedListing = listingTransactionRepo.save(listing);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("listingId", savedListing.getId());
        metadata.put("inventoryItemId", savedListing.getInventory().getId());
        metadata.put("previousConfirmationStatus", previousConfirmationStatus);
        metadata.put("newConfirmationStatus", "SOLD");
        metadata.put("inventoryStatus", savedListing.getInventory().getStatus().name());

        recordListingAudit(
                savedListing,
                "SELLER_REPORTED_LISTING_SOLD",
                previousListingStatus != null ? previousListingStatus.name() : null,
                ListingStatus.DRAFT.name(),
                AuditSource.API,
                "Seller reported that the item had already been sold",
                metadata,
                getSellerActor(savedListing)
        );

        log.info(
                "Listing {} marked as sold by seller and no longer available.",
                savedListing.getId()
        );

        return true;
    }

    /**
     * Finds available listings older than 14 days and sends
     * an availability confirmation email to their sellers.
     */
    public void checkForAvailability() {

        Instant now = Instant.now();

        Instant cutoff = now.minus(LISTING_AGE_DAYS, ChronoUnit.DAYS);

        List<ListingTransaction> listings =
                listingTransactionRepo.findListingsForConfirmationForUpdate(
                        InventoryStatus.AVAILABLE,
                        ListingStatus.PUBLISHED,
                        cutoff
                );

        for (ListingTransaction listing : listings) {

            try {
                String token = UtilService.generateListingConfirmationToken();

                listing.setConfirmationMessageSentAt(now);
                listing.setConfirmationToken(token);
                listing.setConfirmationStatus(null);
                listing.setConfirmationTokenCreatedAt(now);

                ListingTransaction savedListing =
                        listingTransactionRepo.save(listing);

                Map<String, Object> metadata = new HashMap<>();
                metadata.put("listingId", savedListing.getId());
                metadata.put("inventoryItemId", savedListing.getInventory().getId());
                metadata.put("confirmationWindowHours", RESPONSE_WINDOW_HOURS);
                metadata.put("listingAgeDays", LISTING_AGE_DAYS);
                metadata.put("requestedAt", now.toString());

                recordListingAudit(
                        savedListing,
                        "LISTING_CONFIRMATION_REQUESTED",
                        null,
                        "PENDING",
                        AuditSource.SCHEDULED_TASK,
                        "System requested seller confirmation of listing availability",
                        metadata,
                        SYSTEM_ACTOR
                );

                String email = savedListing.getInventory()
                        .getSeller()
                        .getUser()
                        .getUsername();

                String product = savedListing.getInventory()
                        .getProductCatalog()
                        .getName();

                emailNotificationService.checkForAvailabilityWithSeller(
                        email,
                        product,
                        baseUrl,
                        token
                );

                log.info(
                        "Availability confirmation email sent for listing {}.",
                        savedListing.getId()
                );

            } catch (Exception e) {
                log.error(
                        "Could not send availability confirmation for listing {}.",
                        listing.getId(),
                        e
                );
            }
        }
    }

    /**
     * Expires confirmation requests that have not received
     * a response within 24 hours.
     *
     * The listing is moved to draft and is no longer visible to buyers.
     */
    @Transactional
    public void expirePendingConfirmations() {

        Instant expiryTime = Instant.now()
                .minus(RESPONSE_WINDOW_HOURS, ChronoUnit.HOURS);

        List<ListingTransaction> expiredListings =
                listingTransactionRepo.findExpiredConfirmations(expiryTime);

        for (ListingTransaction listing : expiredListings) {

            ListingStatus previousListingStatus = listing.getListingStatus();
            String previousConfirmationStatus = listing.getConfirmationStatus();

            listing.setListingStatus(ListingStatus.DRAFT);

            // Invalidate expired confirmation request.
            listing.setConfirmationToken(null);
            listing.setConfirmationTokenCreatedAt(null);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("listingId", listing.getId());
            metadata.put("inventoryItemId", listing.getInventory().getId());
            metadata.put("previousConfirmationStatus", previousConfirmationStatus);
            metadata.put("responseWindowHours", RESPONSE_WINDOW_HOURS);
            metadata.put("expiredAt", Instant.now().toString());

            recordListingAudit(
                    listing,
                    "LISTING_CONFIRMATION_EXPIRED",
                    previousListingStatus != null ? previousListingStatus.name() : null,
                    ListingStatus.DRAFT.name(),
                    AuditSource.SCHEDULED_TASK,
                    "Seller did not respond to the listing availability confirmation request",
                    metadata,
                    SYSTEM_ACTOR
            );

            log.info(
                    "Availability confirmation expired for listing {}.",
                    listing.getId()
            );
        }
    }

    private boolean isTokenExpired(ListingTransaction listing) {

        if (listing.getConfirmationTokenCreatedAt() == null) {
            return true;
        }

        Instant expiryTime = listing.getConfirmationTokenCreatedAt()
                .plus(RESPONSE_WINDOW_HOURS, ChronoUnit.HOURS);

        return Instant.now().isAfter(expiryTime);
    }

    private void expireConfirmation(ListingTransaction listing) {

        ListingStatus previousListingStatus = listing.getListingStatus();

        listing.setListingStatus(ListingStatus.DRAFT);

        ListingTransaction savedListing = listingTransactionRepo.save(listing);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("listingId", savedListing.getId());
        metadata.put("inventoryItemId", savedListing.getInventory().getId());
        metadata.put("expiredAt", Instant.now().toString());
        metadata.put("expirationReason", "SELLER_RESPONSE_WINDOW_EXPIRED");

        recordListingAudit(
                savedListing,
                "LISTING_CONFIRMATION_EXPIRED",
                previousListingStatus != null ? previousListingStatus.name() : null,
                ListingStatus.DRAFT.name(),
                AuditSource.SYSTEM,
                "Listing confirmation token expired before seller response",
                metadata,
                SYSTEM_ACTOR
        );
    }

    private AuditActor getSellerActor(ListingTransaction listing) {

        return new AuditActor(
                String.valueOf(
                        listing.getInventory()
                                .getSeller()
                                .getUser()
                                .getId()
                ),
                "USER"
        );
    }

    private void recordListingAudit(
            ListingTransaction listing,
            String eventType,
            String previousValue,
            String newValue,
            AuditSource source,
            String description,
            Map<String, Object> metadata,
            AuditActor actor
    ) {

        AuditEventCommand command = new AuditEventCommand(
                "LISTING_TRANSACTION",
                String.valueOf(listing.getId()),
                eventType,
                previousValue,
                newValue,
                source,
                description,
                metadata,
                null,
                null,
                null
        );

        businessAuditService.record(command, actor);
    }
}
