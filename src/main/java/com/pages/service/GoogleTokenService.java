package com.pages.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.pages.dto.GoogleUserData;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.GeneralSecurityException;

@Service
@RequiredArgsConstructor
public class GoogleTokenService {

    private final GoogleIdTokenVerifier verifier;
    private final MessageSource messageSource;

    public GoogleUserData verify(String credential) {

        if (credential == null || credential.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                   messageSource.getMessage( "api.google.login.error",null, LocaleContextHolder
                           .getLocale())
            );
        }

        try {

            GoogleIdToken token = verifier.verify(credential);

            if (token == null) {
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        messageSource.getMessage( "api.google.login.invalid",null, LocaleContextHolder
                                .getLocale())
                );
            }

            GoogleIdToken.Payload payload = token.getPayload();

            if (!Boolean.TRUE.equals(payload.getEmailVerified())) {
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        messageSource.getMessage( "api.google.login.email",null, LocaleContextHolder
                                .getLocale())
                );
            }

            if (payload.getSubject() == null
                    || payload.getEmail() == null) {

                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        messageSource.getMessage( "api.google.login.account",null, LocaleContextHolder
                                .getLocale())
                );
            }

            return new GoogleUserData(
                    payload.getSubject(),
                    payload.getEmail(),
                    (String) payload.get("given_name"),
                    (String) payload.get("family_name")
            );

        } catch (GeneralSecurityException | IOException e) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    messageSource.getMessage( "api.google.login.error",null, LocaleContextHolder
                            .getLocale())
            );
        }
    }
}
