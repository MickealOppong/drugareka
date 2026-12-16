package com.pages.enums;


public enum TrackingEvent {

    PAGE_VIEWED,
    CATEGORY_VIEWED,
    PRODUCT_VIEWED,
    PRODUCT_SEARCHED,
    SEARCH_NO_RESULTS,

    SELL_CLICKED,
    REGISTRATION_STARTED,
    REGISTRATION_COMPLETED,

    VIP_CLICKED,
    VIP_REGISTRATION_COMPLETED,

    LISTING_STARTED,
    LISTING_PUBLISHED,

    ADDED_TO_CART,
    CHECKOUT_STARTED,
    PAYMENT_FAILED,
    PURCHASE_COMPLETED,

    APPLICATION_ERROR,

    PRODUCT_CLICKED;

    // Legacy values retained so existing database rows remain readable.
    public boolean isBehavioural() {
        return switch (this) {
            case REGISTRATION_COMPLETED, VIP_REGISTRATION_COMPLETED, LISTING_PUBLISHED, PURCHASE_COMPLETED, PAYMENT_FAILED, APPLICATION_ERROR -> false;
            default -> true;
        };
    }
}