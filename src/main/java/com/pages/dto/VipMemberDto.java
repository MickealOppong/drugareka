package com.pages.dto;

public record VipMemberDto(
        Long userId,
        String firstName,
        String lastName,
        String email
) {}
