package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.config.PasswordConfig;
import com.pages.dto.*;
import com.pages.enums.AuditSource;
import com.pages.enums.UserRole;
import com.pages.exception.EntityNotFoundException;
import com.pages.exception.InvalidOperationException;
import com.pages.model.AppUser;
import com.pages.model.AppUserRole;
import com.pages.model.SellerProfile;
import com.pages.repository.AppUserRepo;
import com.pages.repository.AppUserRoleRepo;
import com.pages.repository.GlobalAddressRepo;
import com.pages.repository.SellerProfileRepo;
import com.pages.util.GlobalAddress;
import com.pages.util.UtilService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static com.pages.util.UtilService.formatRoleInput;



@Slf4j
@Service
@RequiredArgsConstructor
public class AppUserDetailsService implements UserDetailsService {

    @Autowired
    private PasswordConfig passwordConfig;


    private final AppUserRepo appUserRepo;
    private final AppUserRoleRepo appUserRoleRepo;
    private final GlobalAddressRepo globalAddressRepo;
    private final EmailNotificationService emailNotificationService;
    private final MessageSource messageSource;
    private final SellerProfileRepo sellerProfileRepo;
    private final VipMembershipService vipMembershipService;
    private final BusinessAuditService businessAuditService;



    public Long totalUsers(Instant date){
        return appUserRepo.countByCreatedAtBefore(date);
    }

    public ResponseDto<Object> resetPasswordRequest(String email){
        AppUser appUser = appUserRepo.findByUsername(email.trim()).orElse(null);
        if(appUser!=null){

            String token = UtilService.generatePasswordResetToken();
            appUser.setPasswordResetToken(token);

            //token expires period
            Instant expiresAt = Instant.now().plus(24, ChronoUnit.HOURS);
            appUser.setTokenExpiresAt(expiresAt);
            appUserRepo.save(appUser);

            emailNotificationService.sendPasswordResetEmail(email,token);
            return ResponseDto.builder()
                    .httpStatus(HttpStatus.OK.value())
                    .message(messageSource.getMessage("api.appUser.password.reset",null,LocaleContextHolder.getLocale()))
                    .data(true)
                    .build();
        }
        return ResponseDto.builder()
                .httpStatus(HttpStatus.BAD_REQUEST.value())
                .message(messageSource.getMessage("api.appUser.email.not_found",null, LocaleContextHolder.getLocale()))
                .data(false)
                .build();
    }
    @Override
    public UserDetails loadUserByUsername( String username) throws UsernameNotFoundException {
        AppUser appUser = appUserRepo.findByUsername(username).orElseThrow(()->new UsernameNotFoundException(""));
        return new User(appUser.getUsername(),appUser.getPassword(),appUser.getAuthorities());
    }

    public Boolean hasAddress(Long userId){
        GlobalAddress address =globalAddressRepo.findByAppUserId(userId).orElse(null);
        return address != null;
    }


    public void addSellerRole(AppUser appUser){
        AppUser user = getAppUserByUsername(appUser.getUsername());

        //find or create role
        AppUserRole sellerRole = appUserRoleRepo.findByRole(UserRole.ROLE_SELLER.name()).orElseGet(()->{
            AppUserRole seller = new AppUserRole("ROEL_SELLER");
            return appUserRoleRepo.save(seller);
        });

        //update user role
        if(!user.getUserRoles().contains(sellerRole)){
            //if not present add
            user.addRole(sellerRole);
            //save user
            appUserRepo.save(user);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            user.getId().toString(),
                            "USER_ROLE_ADDED",
                            null,
                            UserRole.ROLE_SELLER.name(),
                            AuditSource.API,
                            "Seller role added to user account",
                            Map.of(
                                    "userId", user.getId(),
                                    "addedRole", UserRole.ROLE_SELLER.name()
                            ),
                            user.getId().toString(),
                            null,
                            null
                    )
            );
        }


    }

    public boolean hasStripeCustomerId(Long userId){
        return appUserRepo.existsByIdAndStripeCustomerIdIsNotNull(userId);
    }

    @Transactional
    public ResponseDto<Object> deleteMyAccount(Jwt jwt) {

        String username = jwt.getSubject();

        AppUser user = appUserRepo.findByUsername(username)
                .orElseThrow(() -> new EntityNotFoundException("User does not exist"));

        Long userId = user.getId();

        // delete post media here (or after commit if external storage)


        //log.info("{}",mediaToDelete);
        //delete profile media
        // Media profileMedia = user.getMedia();

        //delete all notifications


        appUserRepo.delete(user);
        businessAuditService.record(
                new AuditEventCommand(
                        "USER",
                        userId.toString(),
                        "USER_ACCOUNT_DELETED",
                        "ACTIVE",
                        "DELETED",
                        AuditSource.API,
                        "User deleted their own account",
                        Map.of(
                                "userId", userId,
                                "deletionType", "SELF_SERVICE"
                        ),
                        userId.toString(),
                        null,
                        null
                )
        );

        return ResponseDto.builder()
                .httpStatus(HttpStatus.OK.value())
                .message("Account deleted successfully")
                .data(true)
                .build();
    }




    @Transactional
    public ResponseDto<Object> add(UserRegistrationRequest userRegistrationRequest){

        try{
            if(alreadyExist(userRegistrationRequest.getEmail().trim())){
                throw new InvalidOperationException("Choose a different email");
            }

            AppUserRole userRole = appUserRoleRepo.findByRole("ROLE_USER").orElseThrow(()->new EntityNotFoundException("Role does not exist"));

            //create user
            AppUser appUser = new AppUser(userRegistrationRequest.getFirstName(),userRegistrationRequest.getLastName(),userRegistrationRequest.getEmail()
                    ,passwordConfig.passwordEncoder().encode(userRegistrationRequest.getPassword()),userRegistrationRequest.getDob(),userRegistrationRequest.isTermsAccepted());

            //set user Role
            appUser.setUserRoles(Set.of(userRole));
            //persist user
            appUserRepo.save(appUser);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "USER_REGISTERED",
                            null,
                            "REGISTERED",
                            AuditSource.API,
                            "New user account registered",
                            Map.of(
                                    "registrationType", "STANDARD",
                                    "userId", appUser.getId()
                            ),
                            appUser.getId().toString(),
                            null,
                            null
                    ),
                    new AuditActor(appUser.getId().toString(), "USER")
            );

            return ResponseDto.builder()
                    .data(true)
                    .httpStatus(HttpStatus.OK.value())
                    .message("Created")
                    .build();
        }catch (Exception e){
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .message(e.getMessage())
                    .build();
        }
    }


    @Transactional
    public AppUser addVipMember(VipMembershipRequest request) {

        Locale locale = LocaleContextHolder.getLocale();

        if (!request.isTermsAccepted()) {
            throw new InvalidOperationException(
                    messageSource.getMessage(
                            "vip.terms.required", null, locale
                    )
            );
        }

        String email = request.getEmail()
                .trim()
                .toLowerCase(Locale.ROOT);

        Optional<AppUser> existingUser =
                appUserRepo.findByUsernameIgnoreCase(email);

        if (existingUser.isPresent()) {

            AppUser appUser = existingUser.get();

            if (vipMembershipService.existMember(appUser.getId())) {
                throw new InvalidOperationException(
                        messageSource.getMessage(
                                "api.vip.membership.exists",
                                null,
                                locale
                        )
                );
            }

            vipMembershipService.findOrCreate(appUser);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "VIP_MEMBERSHIP_REGISTERED",
                            null,
                            "ACTIVE",
                            AuditSource.API,
                            "Existing user registered for VIP membership",
                            Map.of(
                                    "registrationType", "VIP",
                                    "userId", appUser.getId()
                            ),
                            appUser.getId().toString(),
                            null,
                            null
                    ),
                    new AuditActor(appUser.getId().toString(), "USER")
            );

            String vipEmail = appUser.getUsername();
            String name = appUser.getFirstName()+" "+appUser.getLastName();
            emailNotificationService.notifyVipRegistration(vipEmail, name);
            return appUser;
        }

        AppUserRole userRole = appUserRoleRepo
                .findByRole("ROLE_USER")
                .orElseThrow(() ->
                        new IllegalStateException(
                                "ROLE_USER does not exist"
                        )
                );

        AppUser appUser = new AppUser(
                request.getFirstName().trim(),
                request.getLastName().trim(),
                email,
                request.isTermsAccepted()
        );

        appUser.setUserRoles(Set.of(userRole));

        AppUser savedUser = appUserRepo.save(appUser);


        vipMembershipService.findOrCreate(savedUser);

        businessAuditService.record(
                new AuditEventCommand(
                        "USER",
                        savedUser.getId().toString(),
                        "VIP_MEMBERSHIP_REGISTERED",
                        null,
                        "ACTIVE",
                        AuditSource.API,
                        "New user registered with VIP membership",
                        Map.of(
                                "registrationType", "VIP",
                                "userId", savedUser.getId()
                        ),
                        savedUser.getId().toString(),
                        null,
                        null
                ),
                new AuditActor(savedUser.getId().toString(), "USER")
        );

        String vipEmail = savedUser.getUsername();
        String name = savedUser.getFirstName()+" "+savedUser.getLastName();
        emailNotificationService.notifyVipRegistration(vipEmail, name);
        return savedUser;
    }



    @Transactional
    public void addUser(UserData request){

        if(alreadyExist(request.getEmail().trim())){
            throw new InvalidOperationException("Choose a different email");
        }

        LocalDate dob = LocalDate.parse(request.getDob());

        AppUser appUser = AppUser.builder()
                .firstName(request.getFirstName())
                .lastName(request.getLastName())
                .username(request.getEmail())
                .dateOfBirth(dob)
                .password(passwordConfig.passwordEncoder().encode("password"))
                .isTermsAccepted(true)
                .enabled(request.isActive())
                .accountNonExpired(true)
                .accountNonLocked(true)
                .credentialsNonExpired(true)
                .build();

        appUserRoleRepo.findByRole(formatRoleInput(request.getRole())).ifPresent(role -> appUser.setUserRoles(Set.of(role)));
        appUserRepo.save(appUser);

        businessAuditService.record(
                new AuditEventCommand(
                        "USER",
                        appUser.getId().toString(),
                        "USER_CREATED_BY_ADMIN",
                        null,
                        "CREATED",
                        AuditSource.ADMIN,
                        "User account created by administrator",
                        Map.of(
                                "userId", appUser.getId(),
                                "enabled", appUser.isEnabled()
                        ),
                        appUser.getId().toString(),
                        null,
                        null
                )
        );

    }

    public AppUser getAppUserByUsername(String username){
        return appUserRepo.findByUsername(username).orElseThrow(()->new UsernameNotFoundException(username+ " "+"does not exist"));
    }


    public List<UserDetailsDto> getNewUsersCreated(Instant previous,Instant current){
        return appUserRepo.findAllByCreatedAtBetween(previous,current).stream().map(user->{
            return UserDetailsDto.builder()
                    .firstName(user.getFirstName())
                    .lastName(user.getLastName())
                    .roles(user.getUserRoles().stream().map(AppUserRole::getRole).collect(Collectors.toSet()))
                    .userId(user.getId())
                    .email(user.getUsername())
                    .build();
        }).toList();
    }


    public AppUser getAppUserId(Long id){
        return appUserRepo.findById(id).orElseThrow(()->new UsernameNotFoundException(id+ " "+"does not exist"));
    }

    public ResponseDto<Object> getAppUser(Jwt jwt){
        if(jwt==null){
            return ResponseDto.builder()
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .data(null)
                    .message("Not authorised")
                    .build();
        }

        AppUser appUser= appUserRepo.findByUsername(jwt.getSubject())
                .orElseThrow(()->new UsernameNotFoundException("User does not exist"));

        //seller profile for id
        Long sellerProfileId = sellerProfileRepo.findByUserId(appUser.getId()).map(SellerProfile::getId).orElse(null);

        //address
        GlobalAddress address =globalAddressRepo.findByAppUserId(appUser.getId()).orElse(null);
        AddressResponse addressResponse=null;
        if(address!=null){
            addressResponse=  AddressResponse.builder()
                    .contact(address.getContact())
                    .country(address.getCountry())
                    .city(address.getCity())
                    .postalCode(address.getPostCode())
                    .street(address.getStreet())
                    .build();
        }
        UserDetailsDto userDetailsDto = UserDetailsDto.builder()
                .userId(appUser.getId())
                .email(appUser.getUsername())
                .firstName(appUser.getFirstName())
                .sellerId(sellerProfileId)
                .lastName(appUser.getLastName())
                .address(addressResponse)

                .roles(appUser.getUserRoles().stream().map(AppUserRole::getRole).collect(Collectors.toSet()))
                .build();
        return ResponseDto.builder()
                .httpStatus(HttpStatus.OK.value())
                .data(userDetailsDto)
                .message("Success")
                .build();
    }

    public boolean alreadyExist(String username){
        return appUserRepo.findByUsername(username).isPresent();
    }
    public ListPageUsers allUsers(int page,int size){

        Pageable pageable = PageRequest.of(
                page == 0 ? page : page - 1,
                size,
                Sort.by(Sort.Direction.DESC, "createdAt")
        );

        Page<UserDetailsDto> users = appUserRepo.findAll(pageable).map(appUser -> {

            Long sellerProfileId = sellerProfileRepo.findByUserId(appUser.getId()).map(SellerProfile::getId).orElse(null);

            return UserDetailsDto.builder()
                    .userId(appUser.getId())
                    .firstName(appUser.getFirstName())
                    .lastName(appUser.getLastName())
                    .sellerId(sellerProfileId)
                    .email(appUser.getUsername())
                    .roles(appUser.getUserRoles().stream().map(AppUserRole::getRole).collect(Collectors.toSet()))
                    .build();
        });
        return ListPageUsers.builder()
                .userList(users.getContent())
                .page(users.getNumber())
                .pageSize(users.getSize())
                .accumulatedItems(getAccumulatedItemsFromPage(users.getNumber(),users.getSize(),users.getTotalElements()))
                .totalPages(users.getTotalPages())
                .totalElements(users.getTotalElements())
                .build();
    }





    public Set<String> getRoles(){
        return appUserRoleRepo.findAll().stream().map(AppUserRole::getRole).collect(Collectors.toSet());
    }

    public String getUsernameById(Long id){
        AppUser appUser =appUserRepo.findById(id).orElse(null);
        if(appUser!=null){
            return appUser.getFirstName()+" "+appUser.getLastName();
        }
        return null;
    }

    public int getAccumulatedItemsFromPage(int currentPage,int pageSize,long totalElements){
        // 1. Calculate how many items exist up to the start boundary of the current page
        int itemsBeforeCurrentPage = currentPage * pageSize;

        // 2. Compute the exact remaining items left in the database for this page and beyond
        int remainingItems = (int)totalElements - itemsBeforeCurrentPage;

        // 3.  If remaining items are less than page size,
        // use the exact remainder; otherwise, add a full standard page size block.
        int accumulatedTotal;
        if (remainingItems < pageSize) {
            accumulatedTotal = itemsBeforeCurrentPage + remainingItems; // Caps exactly at TotalElements
        } else {
            accumulatedTotal = itemsBeforeCurrentPage + pageSize;       // Adds a standard full page block
        }
        return accumulatedTotal;
    }

    @Transactional
    public ResponseDto<Object> updateUser(Jwt jwt, UserDetailsUpdateDto userDetailsDto) {
        try {
            if (jwt == null) {
                return ResponseDto.builder()
                        .data(false)
                        .message("User not authorised to update")
                        .httpStatus(HttpStatus.FORBIDDEN.value())
                        .build();
            }
            log.info("Updating user profile: {}", userDetailsDto.getId());

            AppUser appUser = appUserRepo.findByUsername(jwt.getSubject()).orElse(null);
            if (appUser == null) {
                return ResponseDto.builder()
                        .data(false)
                        .message("User profile not found in database registry")
                        .httpStatus(HttpStatus.NOT_FOUND.value())
                        .build();
            }

            // Fetch the existing address to execute differential data checks
            GlobalAddress address = globalAddressRepo.findByAppUserId(appUser.getId()).orElse(null);

            /*
             * ==========================================================================
             *  PROACTIVE MERCHANT ONBOARDING GUARD CHECK
             * ==========================================================================
             * Trigger verification if the user explicitly holds ROLE_SELLER OR if they
             * are providing a bank account number right now to prepare for future selling.
             */

            /*
             * ==========================================================================
             *  DATABASE PERSISTENCE LAYER (Only committed if PayU validation passes)
             * ==========================================================================
             */
            if (StringUtils.hasText(userDetailsDto.getFirstName()))
                appUser.setFirstName(userDetailsDto.getFirstName().trim());
            if (StringUtils.hasText(userDetailsDto.getLastName()))
                appUser.setLastName(userDetailsDto.getLastName().trim());


            if (address != null) {
                if (StringUtils.hasText(userDetailsDto.getStreet()))
                    address.setStreet(userDetailsDto.getStreet().trim());
                if (StringUtils.hasText(userDetailsDto.getCity())) address.setCity(userDetailsDto.getCity().trim());
                if (StringUtils.hasText(userDetailsDto.getContact()))
                    address.setContact(userDetailsDto.getContact().trim());
                if (StringUtils.hasText(userDetailsDto.getPostalCode()))
                    address.setPostCode(userDetailsDto.getPostalCode().trim());
                if (StringUtils.hasText(userDetailsDto.getCountry()))
                    address.setCountry(userDetailsDto.getCountry().trim());
                globalAddressRepo.save(address);
            } else {
                GlobalAddress newAddress = GlobalAddress.builder()
                        .contact(userDetailsDto.getContact())
                        .appUser(appUser)
                        .city(userDetailsDto.getCity())
                        .street(userDetailsDto.getStreet())
                        .postCode(userDetailsDto.getPostalCode())
                        .country(userDetailsDto.getCountry())
                        .build();
                globalAddressRepo.save(newAddress);
            }

            appUserRepo.save(appUser);

            Map<String, Object> profileAuditMetadata = new HashMap<>();
            profileAuditMetadata.put("userId", appUser.getId());
            profileAuditMetadata.put("profileUpdated", true);
            profileAuditMetadata.put("addressUpdated", true);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "USER_PROFILE_UPDATED",
                            "EXISTING_PROFILE",
                            "UPDATED",
                            AuditSource.API,
                            "User profile and address information updated",
                            profileAuditMetadata,
                            appUser.getId().toString(),
                            null,
                            null
                    )
            );

            return ResponseDto.builder()
                    .data(true)
                    .message("User profile successfully updated and synced with payment provider.")
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {
            log.error("Failed to update user profile details", e);
            return ResponseDto.builder()
                    .data(false)
                    .message("Update aborted due to a system processing error: " + e.getMessage())
                    .httpStatus(HttpStatus.INTERNAL_SERVER_ERROR.value())
                    .build();
        }
    }




    @Transactional
    public ResponseDto<Object> changePassword(Jwt jwt,PasswordUpdateDto passwordDto) {

        try {
            if(jwt==null){
                return ResponseDto.builder()
                        .data(false)
                        .message("Not Authorised")
                        .httpStatus(HttpStatus.FORBIDDEN.value())
                        .build();
            }
            AppUser appUser = appUserRepo.findByUsername(jwt.getSubject()).orElse(null);

            if(appUser==null){
                return ResponseDto.builder()
                        .data(false)
                        .message("User not found")
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }
            log.info("Changing password for user: {}", appUser.getId());


            /*
             * ==============================
             * VALIDATION
             * ==============================
             */

            if (!StringUtils.hasText(passwordDto.getCurrentPassword())) {

                return ResponseDto.builder()
                        .data(false)
                        .message("Current password is required")
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            if (!StringUtils.hasText(passwordDto.getNewPassword())) {

                return ResponseDto.builder()
                        .data(false)
                        .message("New password is required")
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            String newPassword = passwordDto
                    .getNewPassword()
                    .trim();


            /*
             * ==============================
             * CHECK CURRENT PASSWORD
             * ==============================
             */

            boolean passwordMatches =
                    passwordConfig
                            .passwordEncoder()
                            .matches(passwordDto
                                    .getCurrentPassword(), appUser.getPassword());

            if (!passwordMatches) {

                return ResponseDto.builder()
                        .data(false)
                        .message("Current password is incorrect")
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            /*
             * ==============================
             * UPDATE PASSWORD
             * ==============================
             */

            String encodedPassword =
                    passwordConfig
                            .passwordEncoder()
                            .encode(newPassword);

            appUser.setPassword(encodedPassword);

            appUserRepo.save(appUser);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "USER_PASSWORD_CHANGED",
                            "PREVIOUS_PASSWORD",
                            "NEW_PASSWORD",
                            AuditSource.API,
                            "User changed account password",
                            Map.of("userId", appUser.getId()),
                            appUser.getId().toString(),
                            null,
                            null
                    )
            );

            return ResponseDto.builder()
                    .data(true)
                    .message("Password changed successfully")
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {
            return ResponseDto.builder()
                    .data(false)
                    .message("Password change failed: " + e.getMessage())
                    .httpStatus(HttpStatus.INTERNAL_SERVER_ERROR.value())
                    .build();
        }
    }

    @Transactional
    public ResponseDto<Object> changeUserPassword(ChangePasswordDto passwordDto) {
        Locale locale = LocaleContextHolder.getLocale();

        try {
            // 1. Fetch user profile linked to the recovery token signature
            AppUser appUser = appUserRepo.findByPasswordResetToken(passwordDto.getToken()).orElse(null);
            if (appUser == null) {
                String msg = messageSource.getMessage("api.appUser.token.not_found", null, "Invalid or unrecognized token.", locale);
                return ResponseDto.builder()
                        .data(false)
                        .message(msg)
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            // 2. Enforce chronological timeline expiry guards
            if (appUser.getTokenExpiresAt() != null && appUser.getTokenExpiresAt().isBefore(Instant.now())) {
                String msg = messageSource.getMessage("api.appUser.password.token_expires", null, "The token has expired.", locale);
                return ResponseDto.builder()
                        .data(false)
                        .message(msg)
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            log.info("Executing transactional password override for User Account ID: {}", appUser.getId());

            /*
             * ==========================================================================
             * FIELD CONSTRAINTS & PRESENCE VALIDATION
             * ==========================================================================
             */
            if (!StringUtils.hasText(passwordDto.getNewPassword())) {
                String msg = messageSource.getMessage("api.appUser.password.new_required", null, "New password is required.", locale);
                return ResponseDto.builder()
                        .data(false)
                        .message(msg)
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            if (!StringUtils.hasText(passwordDto.getConfirmNewPassword())) {
                String msg = messageSource.getMessage("api.appUser.confirm.newPassword_required", null, "Confirm password is required.", locale);
                return ResponseDto.builder()
                        .data(false)
                        .message(msg)
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            String newPassword = passwordDto.getNewPassword().trim();
            String confirmNewPassword = passwordDto.getConfirmNewPassword().trim();


            if (!newPassword.equals(confirmNewPassword)) {
                String msg = messageSource.getMessage("api.appUser.confirm.newPassword_required", null, "Passwords do not match.", locale);
                return ResponseDto.builder()
                        .data(false)
                        .message(msg)
                        .httpStatus(HttpStatus.BAD_REQUEST.value())
                        .build();
            }

            /*
             * ==========================================================================
             * CRUCIAL SECURITY ACTION: HASH & BURN VERIFICATION TOKEN
             * ==========================================================================
             */
            String encodedPassword = passwordConfig.passwordEncoder().encode(newPassword);

            appUser.setPassword(encodedPassword);

            // Burn credentials variables instantly to prevent replay attacks or secondary manipulation loops
            appUser.setTokenExpiresAt(null);
            appUser.setPasswordResetToken(null);

            appUserRepo.save(appUser);

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "USER_PASSWORD_RESET",
                            "RESET_REQUIRED",
                            "RESET_COMPLETED",
                            AuditSource.API,
                            "User successfully reset account password",
                            Map.of("userId", appUser.getId()),
                            appUser.getId().toString(),
                            null,
                            null
                    ),
                    new AuditActor(appUser.getId().toString(), "USER")
            );

            String successMsg = messageSource.getMessage("api.appUser.password.success", null, "Password reset successfully.", locale);
            return ResponseDto.builder()
                    .data(true)
                    .message(successMsg)
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {
            log.error("Fatal transaction dropout during password update workflow loops", e);
            String fallbackMsg = messageSource.getMessage("api.appUser.password.failed", null, "An error occurred.", locale);
            return ResponseDto.builder()
                    .data(false)
                    .message(fallbackMsg)
                    .httpStatus(HttpStatus.INTERNAL_SERVER_ERROR.value())
                    .build();
        }
    }



    @Transactional
    public ResponseDto<Object> deleteUserById(Long userId) {

        try {

            AppUser appUser = appUserRepo.findById(userId)
                    .orElse(null);

            if (appUser == null) {
                return ResponseDto.builder()
                        .httpStatus(HttpStatus.NOT_FOUND.value())
                        .message("User not found")
                        .build();
            }

            if (appUser.isSysAdmin()) {
                return ResponseDto.builder()
                        .httpStatus(HttpStatus.FORBIDDEN.value())
                        .message("You cannot delete a system administrator")
                        .build();
            }

            if (sellerProfileRepo.existsByUserId(userId)) {
                return ResponseDto.builder()
                        .httpStatus(HttpStatus.CONFLICT.value())
                        .message("Cannot delete user with an existing seller profile")
                        .build();
            }

            appUserRepo.delete(appUser);
            appUserRepo.flush();

            businessAuditService.record(
                    new AuditEventCommand(
                            "USER",
                            appUser.getId().toString(),
                            "USER_ACCOUNT_DELETED",
                            "ACTIVE",
                            "DELETED",
                            AuditSource.ADMIN,
                            "User account deleted by administrator",
                            Map.of(
                                    "userId", appUser.getId(),
                                    "deletionType", "ADMIN"
                            ),
                            appUser.getId().toString(),
                            null,
                            null
                    )
            );
            return ResponseDto.builder()
                    .httpStatus(HttpStatus.OK.value())
                    .message("User deleted successfully")
                    .build();

        } catch (DataIntegrityViolationException e) {

            return ResponseDto.builder()
                    .httpStatus(HttpStatus.CONFLICT.value())
                    .message("Cannot delete user because other records "
                            + "are associated with this account.")
                    .build();

        } catch (Exception e) {

            return ResponseDto.builder()
                    .httpStatus(HttpStatus.INTERNAL_SERVER_ERROR.value())
                    .message("An error occurred while deleting the user.")
                    .build();
        }
    }

    public List<VipMemberDto> getVipMembers(){
        return vipMembershipService
                .getAllMembers();
    }

}