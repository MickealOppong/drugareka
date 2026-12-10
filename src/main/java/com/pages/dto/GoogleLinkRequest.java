package com.pages.dto;


import jakarta.validation.constraints.NotBlank;

public record GoogleLinkRequest(

        @NotBlank
        String credential,

        @NotBlank
        String password

) {}
