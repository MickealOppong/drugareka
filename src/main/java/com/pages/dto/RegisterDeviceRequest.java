package com.pages.dto;

import com.pages.enums.DevicePlatform;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RegisterDeviceRequest {

    @NotBlank
    @Size(max = 2048)
    private String token;

    @NotNull
    private DevicePlatform platform;

    private String language = "en";

    public String getLanguage() {
        return "pl".equalsIgnoreCase(language) ? "pl" : "en";
    }

    public void setLanguage(String language) {
        this.language = language;
    }
}