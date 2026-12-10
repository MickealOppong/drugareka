package com.pages.controller;

import com.pages.dto.*;
import com.pages.exception.InvalidOperationException;
import com.pages.model.AppUser;
import com.pages.model.AppUserRole;
import com.pages.model.RefreshToken;
import com.pages.model.SellerProfile;
import com.pages.service.AppUserDetailsService;
import com.pages.service.RefreshTokenService;
import com.pages.service.SellerProfileService;
import com.pages.service.TokenService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.*;

import java.util.stream.Collectors;

@Slf4j
@RestController
@RequestMapping("/api/auth")
public class AuthController {


    private final AuthenticationManager authenticationManager;
    private final AppUserDetailsService userDetailsService;
    private final RefreshTokenService refreshTokenService;
    private final TokenService tokenService;
    private final SellerProfileService sellerProfileService;





    public AuthController(AuthenticationManager authenticationManager, AppUserDetailsService userDetailsService,
                          RefreshTokenService refreshTokenService, TokenService tokenService, SellerProfileService sellerProfileService) {
        this.authenticationManager = authenticationManager;
        this.userDetailsService = userDetailsService;
        this.refreshTokenService = refreshTokenService;
        this.tokenService = tokenService;
        this.sellerProfileService = sellerProfileService;
    }





    @PostMapping("/register")
    public ResponseDto<Object> createUser(@Valid @RequestBody UserRegistrationRequest userRegistrationRequest){


        if(userDetailsService.alreadyExist(userRegistrationRequest.getEmail())){
            throw new InvalidOperationException("Email already in use, choose a different email.");

        }
        if(!userRegistrationRequest.isTermsAccepted()){
           throw new InvalidOperationException("You must agree to terms and conditions.");

        }

        return  userDetailsService.add(userRegistrationRequest);

    }


    @PutMapping("/change-password")
    public ResponseDto<Object> changeUserPassword(@RequestBody @Valid ChangePasswordDto dto){
      return  userDetailsService.changeUserPassword(dto);
    }



    @PostMapping("/login")
    public ResponseDto<?> login(@RequestBody UserCredentials credentials){


        try{
            Authentication authenticationRequest = UsernamePasswordAuthenticationToken.unauthenticated(credentials.username(),credentials.password());
            Authentication authenticationResponse = this.authenticationManager.authenticate(authenticationRequest);



            if(authenticationResponse.isAuthenticated()){

                SecurityContextHolder.getContext().setAuthentication(authenticationResponse);

                AppUser appUser = userDetailsService.getAppUserByUsername(credentials.username());


                RefreshToken refreshToken =refreshTokenService.createToken(appUser);

                //seller profile id
                SellerProfile sellerProfile =sellerProfileService.getSellerProfile(appUser.getId());
                Long sellerId =sellerProfile!=null?sellerProfile.getId():null;

                TokenDto tokenDto = TokenDto.builder()
                        .token(tokenService.token(authenticationResponse).orElse(null))
                        .refreshToken(refreshToken.getRefreshToken())
                        .expiredAt(refreshToken.getExpiredAt())
                        .issuedAt(refreshToken.getIssuedAt())
                        .build();
                LoginResponse userDto = LoginResponse.builder()
                        .tokenDto(tokenDto)
                        .email(appUser.getUsername())
                        .userId(appUser.getId())
                        .sellerId(sellerId)
                        .roles(appUser.getUserRoles().stream().map(AppUserRole::getRole).collect(Collectors.toSet()))
                        .firstName(appUser.getFirstName())
                        .hasAddress(userDetailsService.hasAddress(appUser.getId()))
                        .lastName(appUser.getLastName())
                        .build();

                return ResponseDto.builder()
                        .data(userDto)
                        .message("Success")
                        .httpStatus(HttpStatus.OK.value())
                        .build();
            }
            return ResponseDto.builder()
                    .data(null)
                    .message("Could not authenticate username or password")
                    .httpStatus(HttpStatus.UNAUTHORIZED.value())
                    .build();

        }catch (UsernameNotFoundException ex) {
            return ResponseDto.builder()
                    .data(null)
                    .message("Username does not exist.")
                    .httpStatus(HttpStatus.UNAUTHORIZED.value())
                    .build();

        } catch (BadCredentialsException ex) {
            return ResponseDto.builder()
                    .data(null)
                    .message("Incorrect password.")
                    .httpStatus(HttpStatus.UNAUTHORIZED.value())
                    .build();

        } catch (Exception ex) {
            return ResponseDto.builder()
                    .data(null)
                    .message(ex.getMessage())
                    .httpStatus(HttpStatus.UNAUTHORIZED.value())
                    .build();
        }

    }

    @PostMapping("/reset-password-request")
    public ResponseDto<Object> resetPasswordRequest(String email){
        return userDetailsService.resetPasswordRequest(email);
    }

    @DeleteMapping("/logout")
    public ResponseEntity<Boolean> logoutUser(String refreshToken){
        try{
            return ResponseEntity.ok(refreshTokenService.removeToken(refreshToken));
        }catch (Exception  e){
            return ResponseEntity.badRequest().body(false);
        }
    }


}

