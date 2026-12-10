package com.pages.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.pages.enums.GoogleAuthStatus;
import lombok.Builder;
import lombok.Data;

@Builder
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class GoogleAuthResponse {

    private GoogleAuthStatus status;
    private LoginResponse loginResponse;
    private String firstName;
    private String lastName;
    private String email;

    public static GoogleAuthResponse authenticated(
            LoginResponse loginResponse
    ) {
        return GoogleAuthResponse.builder()
                .status(GoogleAuthStatus.AUTHENTICATED)
                .loginResponse(loginResponse)
                .build();
    }

    public static GoogleAuthResponse registrationRequired(
            GoogleUserData data
    ) {
        return GoogleAuthResponse.builder()
                .status(GoogleAuthStatus.REGISTRATION_REQUIRED)
                .firstName(data.firstName())
                .lastName(data.lastName())
                .email(data.email())
                .build();
    }

    public static GoogleAuthResponse accountLinkRequired() {

        return GoogleAuthResponse.builder()
                .status(GoogleAuthStatus.ACCOUNT_LINK_REQUIRED)
                .build();
    }
}
