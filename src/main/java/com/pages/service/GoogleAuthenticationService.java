package com.pages.service;

import com.pages.dto.*;
import com.pages.model.AppUser;
import com.pages.model.AppUserRole;
import com.pages.model.RefreshToken;
import com.pages.model.SellerProfile;
import com.pages.repository.AppUserRepo;
import com.pages.repository.AppUserRoleRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class GoogleAuthenticationService {

    private final GoogleTokenService googleTokenService;

    private final TokenService tokenService;
    private final RefreshTokenService refreshTokenService;
    private final AppUserRepo userRepository;
    private final AppUserRoleRepo userRoleRepo;
    private final SellerProfileService sellerProfileService;
    private final AppUserDetailsService userDetailsService;
    private final AuthenticationManager authenticationManager;

    @Transactional
    public GoogleAuthResponse login(GoogleLoginRequest request) {

        GoogleUserData googleUser =
                googleTokenService.verify(request.credential());

        String email = googleUser.email().trim();

        Optional<AppUser> existingUser =
                userRepository.findByGoogleId(googleUser.googleId());

        if (existingUser.isPresent()) {
            return authenticate(existingUser.get());
        }

        Optional<AppUser> existingEmail =
                userRepository.findByUsernameIgnoreCase(email);

        if (existingEmail.isPresent()) {
            return GoogleAuthResponse.accountLinkRequired();
        }

        // Google is authoritative for Gmail addresses.
        // Other email addresses require additional verification
        // unless verified Google Workspace ownership is established.
        if (!email.toLowerCase(java.util.Locale.ROOT)
                .endsWith("@gmail.com")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Additional email verification required"
            );
        }

        AppUserRole role = userRoleRepo.findByRole("ROLE_USER")
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Default user role not configured"
                ));

        AppUser user = new AppUser(
                googleUser.firstName() != null
                        ? googleUser.firstName().trim() : "",
                googleUser.lastName() != null
                        ? googleUser.lastName().trim() : "",
                email,
                null,
                null,
                true
        );

        user.setGoogleId(googleUser.googleId());
        user.setUserRoles(Set.of(role));
        user.setEnabled(true);

        AppUser savedUser = userRepository.saveAndFlush(user);

        return authenticate(savedUser);
    }


    @Transactional
    public GoogleAuthResponse linkAndLogin(GoogleLinkRequest request) {

        GoogleUserData googleUser =
                googleTokenService.verify(request.credential());

        String email = googleUser.email().trim();

        AppUser user = userRepository.findByUsernameIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid authentication credentials"
                ));

        validateAccount(user);

        // Authenticate the existing Kasoa account.
        try {

            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            user.getUsername(),
                            request.password()
                    )
            );

        } catch (AuthenticationException exception) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid authentication credentials"
            );
        }

        // Prevent replacing an existing linked Google account.
        if (user.getGoogleId() != null
                && !user.getGoogleId().equals(googleUser.googleId())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Another Google account is already linked"
            );
        }

        // Prevent linking the same Google account to multiple users.
        Optional<AppUser> linkedUser =
                userRepository.findByGoogleId(googleUser.googleId());

        if (linkedUser.isPresent()
                && !linkedUser.get().getId().equals(user.getId())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Google account already linked"
            );
        }

        // Link Google to the existing Kasoa account.
        user.setGoogleId(googleUser.googleId());

        AppUser savedUser = userRepository.saveAndFlush(user);

        return authenticate(savedUser);
    }

    @Transactional
    public GoogleAuthResponse register(
            GoogleRegistrationRequest request
    ) {

        GoogleUserData googleUser =
                googleTokenService.verify(request.credential());

        String email = googleUser.email().trim();

        if (userRepository.existsByGoogleId(googleUser.googleId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Google account already registered"
            );
        }

        if (userRepository.findByUsernameIgnoreCase(email).isPresent()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email already registered"
            );
        }

        validateDateOfBirth(request.dateOfBirth());

        if (!request.termsAccepted()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Terms acceptance required"
            );
        }

        AppUserRole role = userRoleRepo.findByRole("ROLE_USER")
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Default user role not configured"
                ));

        AppUser user = new AppUser(
                request.firstName().trim(),
                request.lastName().trim(),
                email,
                null,
                request.dateOfBirth(),
                request.termsAccepted()
        );

        user.setGoogleId(googleUser.googleId());
        user.setUserRoles(Set.of(role));

        AppUser savedUser = userRepository.saveAndFlush(user);

        return authenticate(savedUser);
    }


    @Transactional
    public void linkGoogleAccount(
            Long authenticatedUserId,
            GoogleLoginRequest request
    ) {

        GoogleUserData googleUser =
                googleTokenService.verify(request.credential());

        AppUser user = userRepository.findById(
                authenticatedUserId
        ).orElseThrow(() ->
                new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                )
        );

        validateAccount(user);

        if (!user.getUsername().equalsIgnoreCase(
                googleUser.email()
        )) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Google email does not match account email"
            );
        }

        if (user.getGoogleId() != null) {

            if (user.getGoogleId().equals(
                    googleUser.googleId()
            )) {
                return;
            }

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Another Google account is already linked"
            );
        }

        Optional<AppUser> linkedUser =
                userRepository.findByGoogleId(
                        googleUser.googleId()
                );

        if (linkedUser.isPresent()
                && !linkedUser.get().getId().equals(user.getId())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Google account already linked"
            );
        }

        user.setGoogleId(googleUser.googleId());

        userRepository.saveAndFlush(user);
    }


    @Transactional(readOnly = true)
    private GoogleAuthResponse authenticate(AppUser user) {

        validateAccount(user);

        String accessToken = tokenService.token(user.getUsername())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Failed to generate access token"
                ));

        RefreshToken refreshToken =
                refreshTokenService.createToken(user);

        SellerProfile sellerProfile =
                sellerProfileService.getSellerProfile(user.getId());

        Long sellerId = sellerProfile != null
                ? sellerProfile.getId()
                : null;

        TokenDto tokenDto = TokenDto.builder()
                .token(accessToken)
                .refreshToken(refreshToken.getRefreshToken())
                .expiredAt(refreshToken.getExpiredAt())
                .issuedAt(refreshToken.getIssuedAt())
                .build();

        LoginResponse userDto = LoginResponse.builder()
                .tokenDto(tokenDto)
                .email(user.getUsername())
                .userId(user.getId())
                .sellerId(sellerId)
                .roles(user.getUserRoles()
                        .stream()
                        .map(AppUserRole::getRole)
                        .collect(Collectors.toSet()))
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .hasAddress(userDetailsService.hasAddress(user.getId()))
                .build();

        return GoogleAuthResponse.authenticated(userDto);
    }


    private void validateAccount(AppUser user) {

        if (!user.isEnabled()) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account is disabled"
            );
        }

        // Apply existing suspended, locked,
        // deleted and restricted account checks.
    }


    private void validateDateOfBirth(LocalDate dateOfBirth) {

        if (dateOfBirth == null
                || dateOfBirth.isAfter(
                LocalDate.now().minusYears(18)
        )) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Minimum age is 18"
            );
        }
    }
}
