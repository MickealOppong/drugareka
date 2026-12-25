package com.pages.exception;

public class DeviceTokenNotFoundException extends RuntimeException {
    public DeviceTokenNotFoundException() {
        super("Device token not found");
    }
}