package com.pages.enums;

public enum AuditEventType {

    // =========================
    // LISTINGS
    // =========================
    LISTING_CREATED,
    LISTING_UPDATED,
    LISTING_PUBLISHED,
    LISTING_UNPUBLISHED,
    LISTING_SOLD,
    LISTING_DELETED,

    // =========================
    // ORDERS
    // =========================
    ORDER_CREATED,
    ORDER_CONFIRMED,
    ORDER_CANCELLED,
    ORDER_COMPLETED,
    ORDER_STATUS_CHANGED,

    // =========================
    // PAYMENTS
    // =========================
    PAYMENT_INITIATED,
    PAYMENT_PENDING,
    PAYMENT_PROCESSING,
    PAYMENT_COMPLETED,
    PAYMENT_FAILED,
    PAYMENT_CANCELLED,
    PAYMENT_EXPIRED,
    PAYMENT_STATUS_CHANGED,

    // =========================
    // SHIPMENTS
    // =========================
    SHIPMENT_CREATED,
    SHIPMENT_DISPATCHED,
    SHIPMENT_IN_TRANSIT,
    SHIPMENT_DELIVERED,
    SHIPMENT_DELIVERY_CONFIRMED,
    SHIPMENT_RETURNED,
    SHIPMENT_CANCELLED,
    SHIPMENT_STATUS_CHANGED,

    // =========================
    // PERSONAL COLLECTION
    // =========================
    COLLECTION_CODE_GENERATED,
    COLLECTION_CODE_REGENERATED,
    COLLECTION_CODE_VERIFIED,
    COLLECTION_CODE_FAILED,
    COLLECTION_CONFIRMED,

    // =========================
    // RETURNS
    // =========================
    RETURN_REQUESTED,
    RETURN_APPROVED,
    RETURN_REJECTED,
    RETURN_SHIPMENT_CREATED,
    RETURN_SHIPMENT_UPDATED,
    RETURN_SHIPMENT_DELIVERED,
    RETURN_RECEIPT_CONFIRMED,
    RETURN_COMPLETED,
    RETURN_CANCELLED,
    RETURN_STATUS_CHANGED,

    // =========================
    // REFUNDS
    // =========================
    REFUND_REQUESTED,
    REFUND_APPROVED,
    REFUND_REJECTED,
    REFUND_PROCESSING,
    REFUND_COMPLETED,
    REFUND_FAILED,
    REFUND_CANCELLED,
    REFUND_STATUS_CHANGED,

    // =========================
    // COMPLAINTS
    // =========================
    COMPLAINT_CREATED,
    COMPLAINT_UPDATED,
    COMPLAINT_REVIEWED,
    COMPLAINT_ESCALATED,
    COMPLAINT_RESOLVED,
    COMPLAINT_REJECTED,
    COMPLAINT_CLOSED,

    // =========================
    // USER AND ADMIN ACTIONS
    // =========================
    USER_ACCOUNT_UPDATED,
    USER_ACCOUNT_SUSPENDED,
    USER_ACCOUNT_REACTIVATED,
    ADMIN_ACTION_PERFORMED,

    // =========================
    // GENERAL
    // =========================
    BUSINESS_STATUS_CHANGED,
    BUSINESS_RECORD_UPDATED
}
