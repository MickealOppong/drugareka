package com.pages.dto;

public record GoogleUserData(
        String googleId,
        String email,
        String firstName,
        String lastName
) {
}