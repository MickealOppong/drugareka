package com.pages.controller;

import com.pages.dto.*;
import com.pages.model.AppUser;
import com.pages.service.GoogleAuthenticationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/google")
@RequiredArgsConstructor
public class GoogleAuthController {

    private final GoogleAuthenticationService googleAuthService;

    @PostMapping
    public ResponseEntity<ResponseDto<?>> login(
            @Valid @RequestBody GoogleLoginRequest request
    ) {

        GoogleAuthResponse response = googleAuthService.login(request);

        return ResponseEntity.ok(
                ResponseDto.builder()
                        .data(response)
                        .message("Success")
                        .httpStatus(200)
                        .build()
        );
    }

    @PostMapping("/register")
    public ResponseEntity<ResponseDto<?>> register(
            @Valid @RequestBody GoogleRegistrationRequest request
    ) {

        GoogleAuthResponse response = googleAuthService.register(request);

        return ResponseEntity.ok(
                ResponseDto.builder()
                        .data(response)
                        .message("Success")
                        .httpStatus(200)
                        .build()
        );
    }

    @PostMapping("/link-and-login")
    public ResponseEntity<ResponseDto<?>> linkAndLogin(
            @Valid @RequestBody GoogleLinkRequest request
    ) {

        GoogleAuthResponse response =
                googleAuthService.linkAndLogin(request);

        return ResponseEntity.ok(
                ResponseDto.builder()
                        .data(response)
                        .message("Success")
                        .httpStatus(200)
                        .build()
        );
    }

    @PostMapping("/link")
    public ResponseEntity<Void> link(
            @AuthenticationPrincipal AppUser user,
            @Valid @RequestBody GoogleLoginRequest request
    ) {

        googleAuthService.linkGoogleAccount(
                user.getId(),
                request
        );

        return ResponseEntity.noContent().build();
    }
}