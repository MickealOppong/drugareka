package com.pages.dto;


import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UnregisterDeviceRequest {

    @NotBlank
    @Size(max = 2048)
    private String token;
}
