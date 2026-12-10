package com.pages.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.AssertTrue;

import java.time.LocalDate;

public record GoogleRegistrationRequest(

        @NotBlank
        String credential,

        @NotBlank
        String firstName,

        @NotBlank
        String lastName,

        @NotNull
        @Past
        LocalDate dateOfBirth,

        @AssertTrue
        boolean termsAccepted

) {
}
