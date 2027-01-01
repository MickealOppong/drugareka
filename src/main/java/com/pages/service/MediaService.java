
package com.pages.service;

import com.pages.controller.MediaController;
import com.pages.dto.MediaResponse;
import com.pages.exception.PhotoStorageException;
import com.pages.impl.MediaUtilImpl;
import com.pages.model.Category;
import com.pages.model.InventoryItem;
import com.pages.model.OrderDispute;
import com.pages.repository.MediaRepo;
import com.pages.util.Media;
import com.pages.util.MediaStorageLocation;
import com.pages.util.UtilService;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.MvcUriComponentsBuilder;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Slf4j
@Service
public class MediaService {

    private final MediaRepo mediaRepo;
    private final MediaUtilImpl mediaUtil;
    private final MediaStorageLocation storage;

    public MediaService(
            MediaRepo mediaRepo,
            MediaUtilImpl mediaUtil,
            MediaStorageLocation storage) {
        this.mediaRepo = mediaRepo;
        this.mediaUtil = mediaUtil;
        this.storage = storage;
    }

    // ---------------------------------------------------------
    // Category images
    // ---------------------------------------------------------

    @Transactional
    public void uploadCategoryImage(MultipartFile file, Category category) {
        updateCategoryImage(file, category);
    }

    @Transactional
    public void updateCategoryImage(MultipartFile file, Category category) {

        if (file == null || file.isEmpty()) {
            return;
        }

        if (category == null || category.getId() == null) {
            throw new IllegalArgumentException(
                    "A persisted category is required before uploading an image"
            );
        }

        String hash = calculateSHA256(file);

        Optional<Media> existing = mediaRepo.findByCategory(category);

        if (existing.isPresent()
                && hash.equals(existing.get().getFileHash())) {

            Media current = existing.get();

            // The database record exists, but the physical file may be missing.
            restoreExistingFile(file, current);

            log.debug(
                    "Category image already exists. Verified storage path: {}",
                    current.getPath()
            );
            return;
        }

        String filename = UUID.randomUUID() + "-"
                + safeFilename(file.getOriginalFilename());

        String key = storage.getCategoryImageKey(category.getId(), filename);

        Media media = existing.orElseGet(Media::new);
        String oldKey = media.getPath();

        media.setCategory(category);
        media.setContentType(file.getContentType());
        media.setFileName(filename);
        media.setPath(key);
        media.setFileHash(hash);
        media.setSortOrder(category.getSortOrder());

        // Store the file before changing the database reference.
        mediaUtil.store(file, key);

        try {
            mediaRepo.saveAndFlush(media);
        } catch (RuntimeException e) {
            deleteQuietly(key);
            throw e;
        }

        if (oldKey != null && !oldKey.isBlank() && !oldKey.equals(key)) {
            deleteAfterCommit(oldKey);
        }
    }

    public void saveMedia(MultipartFile image, Category category) {
        updateCategoryImage(image, category);
    }

    public Media categoryImage(Category category) {
        return mediaRepo.findByCategory(category).orElse(null);
    }

    public MediaResponse getCategoryImage(Category category) {
        return mediaRepo.findByCategory(category)
                .map(this::toResponse)
                .orElse(null);
    }

    @Transactional
    public void deleteByCategory(Category category) throws IOException {

        Optional<Media> existing = mediaRepo.findFirstByCategory(category);

        if (existing.isEmpty()) {
            return;
        }

        Media media = existing.get();
        String key = media.getPath();

        mediaRepo.delete(media);
        mediaRepo.flush();

        deleteAfterCommit(key);
    }

    // ---------------------------------------------------------
    // Listing images
    // ---------------------------------------------------------

    @Transactional
    public void uploadProductImage(
            MultipartFile[] files,
            Integer[] sortOrders,
            InventoryItem item) {
        updateMediaFile(files, sortOrders, item);
    }

    @Transactional
    public void uploadReturnImage(
            MultipartFile[] files,
            Integer[] sortOrders,
            OrderDispute dispute) {
        updateMediaFile(files, sortOrders, dispute);
    }

    public void saveMedia(
            MultipartFile[] files,
            Integer[] sortOrders,
            InventoryItem item) {
        updateMediaFile(files, sortOrders, item);
    }

    @Transactional
    public void updateMedia(
            MultipartFile[] files,
            Integer[] sortOrders,
            InventoryItem item) {
        updateMediaFile(files, sortOrders, item);
    }

    @Transactional
    public void updateMediaFile(
            MultipartFile[] files,
            Integer[] sortOrders,
            InventoryItem item) {

        if (item == null || item.getId() == null) {
            throw new IllegalArgumentException(
                    "A persisted listing is required before uploading images"
            );
        }

        if (files == null) {
            files = new MultipartFile[0];
        }

        List<Media> existing =
                mediaRepo.findAllByInventoryItemId(item.getId());

        Map<String, Media> existingByHash = new HashMap<>();

        for (Media media : existing) {
            if (media.getFileHash() != null) {
                existingByHash.putIfAbsent(media.getFileHash(), media);
            }
        }

        Set<String> retainedHashes = new HashSet<>();
        List<String> obsoleteKeys = new ArrayList<>();

        for (int i = 0; i < files.length; i++) {

            MultipartFile file = files[i];

            if (file == null || file.isEmpty()) {
                continue;
            }

            String hash = calculateSHA256(file);

            if (retainedHashes.contains(hash)) {
                continue;
            }

            int sortOrder = resolveSortOrder(sortOrders, i);

            Media matching = existingByHash.get(hash);

            if (matching != null) {

                // Reuse the existing database record and exact stored path.
                matching.setSortOrder(sortOrder);

                // Restore the physical file if it was lost during a restore.
                restoreExistingFile(file, matching);

                mediaRepo.save(matching);

                retainedHashes.add(hash);
                continue;
            }

            String filename = UUID.randomUUID() + "-"
                    + safeFilename(file.getOriginalFilename());

            String key = storage.getListingImageKey(item.getId(), filename);

            Media newMedia = Media.builder()
                    .inventoryItem(item)
                    .contentType(file.getContentType())
                    .fileName(filename)
                    .path(key)
                    .fileHash(hash)
                    .sortOrder(sortOrder)
                    .build();

            // Physical storage and database use the same filename and path.
            mediaUtil.store(file, key);

            try {
                mediaRepo.save(newMedia);
            } catch (RuntimeException e) {
                deleteQuietly(key);
                throw e;
            }

            retainedHashes.add(hash);
        }

        // Remove database references for images no longer submitted.
        for (Media old : existing) {

            String hash = old.getFileHash();

            if (hash == null || !retainedHashes.contains(hash)) {
                obsoleteKeys.add(old.getPath());
                mediaRepo.delete(old);
            }
        }

        mediaRepo.flush();

        // Do not delete physical files until the database transaction commits.
        deleteAfterCommit(obsoleteKeys);
    }

    // ---------------------------------------------------------
    // Return / dispute images
    // ---------------------------------------------------------

    @Transactional
    public void updateMediaFile(
            MultipartFile[] files,
            Integer[] sortOrders,
            OrderDispute item) {

        if (item == null || item.getId() == null) {
            throw new IllegalArgumentException(
                    "A persisted return is required before uploading images"
            );
        }

        if (files == null) {
            files = new MultipartFile[0];
        }

        List<Media> existing = mediaRepo.findByOrderDispute(item);

        log.info("Existing dispute media count: {}", existing.size());

        Map<String, Media> existingByHash = new HashMap<>();

        for (Media media : existing) {
            if (media.getFileHash() != null) {
                existingByHash.putIfAbsent(media.getFileHash(), media);
            }
        }

        Set<String> retainedHashes = new HashSet<>();
        List<String> obsoleteKeys = new ArrayList<>();

        for (int i = 0; i < files.length; i++) {

            MultipartFile file = files[i];

            if (file == null || file.isEmpty()) {
                continue;
            }

            String hash = calculateSHA256(file);

            if (retainedHashes.contains(hash)) {
                continue;
            }

            int sortOrder = resolveSortOrder(sortOrders, i);

            Media matching = existingByHash.get(hash);

            if (matching != null) {

                matching.setSortOrder(sortOrder);

                // Restore missing files at their existing database paths.
                restoreExistingFile(file, matching);

                mediaRepo.save(matching);

                retainedHashes.add(hash);
                continue;
            }

            String filename = UUID.randomUUID() + "-"
                    + safeFilename(file.getOriginalFilename());

            String key = storage.getDisputeImageKey(item.getId(), filename);

            Media newMedia = Media.builder()
                    .orderDispute(item)
                    .contentType(file.getContentType())
                    .fileName(filename)
                    .path(key)
                    .fileHash(hash)
                    .sortOrder(sortOrder)
                    .build();

            // Write the file before saving the database reference.
            mediaUtil.store(file, key);

            try {
                mediaRepo.save(newMedia);
            } catch (RuntimeException e) {
                deleteQuietly(key);
                throw e;
            }

            retainedHashes.add(hash);
        }

        for (Media old : existing) {

            String hash = old.getFileHash();

            if (hash == null || !retainedHashes.contains(hash)) {
                obsoleteKeys.add(old.getPath());
                mediaRepo.delete(old);
            }
        }

        mediaRepo.flush();

        deleteAfterCommit(obsoleteKeys);
    }

    public MediaResponse getListingMainImage(Long inventoryItemId) {
        return mediaRepo.findFirstByInventoryItemId(inventoryItemId)
                .map(this::toResponse)
                .orElse(null);
    }

    public List<MediaResponse> getImageList(Long inventoryItemId) {
        return mediaRepo.findAllByInventoryItemId(inventoryItemId)
                .stream()
                .sorted(Comparator.comparing(
                        Media::getSortOrder,
                        Comparator.nullsLast(Integer::compareTo)))
                .map(this::toResponse)
                .toList();
    }

    public List<MediaResponse> getDisputeImageList(OrderDispute dispute) {
        return mediaRepo.findAllByOrderDispute(dispute)
                .stream()
                .sorted(Comparator.comparing(
                        Media::getSortOrder,
                        Comparator.nullsLast(Integer::compareTo)))
                .map(this::toResponse)
                .toList();
    }

    // ---------------------------------------------------------
    // Generic uploads
    // ---------------------------------------------------------

    public Media saveMedia(MultipartFile image) {

        if (image == null || image.isEmpty()) {
            throw new PhotoStorageException("Cannot store an empty image");
        }

        String filename = UUID.randomUUID() + "-"
                + safeFilename(image.getOriginalFilename());

        String key = storage.getCompanyImageKey(filename);

        Media media = Media.builder()
                .contentType(image.getContentType())
                .fileName(filename)
                .path(key)
                .fileHash(calculateSHA256(image))
                .build();

        mediaUtil.store(image, key);

        try {
            return mediaRepo.save(media);
        } catch (RuntimeException e) {
            deleteQuietly(key);
            throw e;
        }
    }

    public Resource getResource(String relativeKey) {
        return mediaUtil.loadAsResource(relativeKey);
    }

    // ---------------------------------------------------------
    // Deletion
    // ---------------------------------------------------------

    @Transactional
    public void delete(Long id) throws IOException {

        Optional<Media> result = mediaRepo.findById(id);

        if (result.isEmpty()) {
            return;
        }

        Media media = result.get();
        String key = media.getPath();

        mediaRepo.delete(media);
        mediaRepo.flush();

        deleteAfterCommit(key);
    }

    @Transactional
    public void delete(String relativeKey) throws IOException {
        mediaRepo.deleteByPath(relativeKey);
        deleteAfterCommit(relativeKey);
    }

    @Transactional
    public void deleteAll(List<String> relativeKeys) throws IOException {

        if (relativeKeys == null || relativeKeys.isEmpty()) {
            return;
        }

        for (String key : relativeKeys) {
            delete(key);
        }
    }

    @Transactional
    public void deleteAllByInventoryItem(InventoryItem item)
            throws IOException {

        if (item == null || item.getId() == null) {
            return;
        }

        List<Media> images =
                mediaRepo.findAllByInventoryItemId(item.getId());

        mediaRepo.deleteByInventoryItem(item);
        mediaRepo.flush();

        List<String> keys = images.stream()
                .map(Media::getPath)
                .filter(Objects::nonNull)
                .toList();

        deleteAfterCommit(keys);
    }

    // ---------------------------------------------------------
    // Existing-file recovery
    // ---------------------------------------------------------

    /**
     * Restores an existing image using its exact database path.
     *
     * Does not generate a new UUID, change the filename, or create
     * another Media record.
     */
    private void restoreExistingFile(MultipartFile file, Media existing) {

        if (existing == null) {
            throw new IllegalArgumentException(
                    "Existing media record is required"
            );
        }

        String key = existing.getPath();
        String filename = existing.getFileName();

        if (key == null || key.isBlank()) {
            throw new PhotoStorageException(
                    "Existing media record has no storage path. Media ID: "
                            + existing.getId()
            );
        }

        if (filename == null || filename.isBlank()) {
            throw new PhotoStorageException(
                    "Existing media record has no filename. Media ID: "
                            + existing.getId()
            );
        }

        String storedFilename = Path.of(key)
                .getFileName()
                .toString();

        if (!storedFilename.equals(filename)) {
            throw new PhotoStorageException(
                    "Database filename does not match its storage path. Media ID: "
                            + existing.getId()
            );
        }

        if (!mediaUtil.exists(key)) {

            log.warn(
                    "Media file missing. Restoring media ID {} at existing path {}",
                    existing.getId(),
                    key
            );

            mediaUtil.store(file, key);

            if (!mediaUtil.exists(key)) {
                throw new PhotoStorageException(
                        "Media restoration failed: " + key
                );
            }

            log.info(
                    "Restored media ID {} at {}",
                    existing.getId(),
                    key
            );
        }
    }

    // ---------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------

    private MediaResponse toResponse(Media media) {
        return MediaResponse.builder()
                .image(MvcUriComponentsBuilder
                        .fromMethodName(
                                MediaController.class,
                                "serveFile",
                                media.getPath())
                        .build()
                        .toUri()
                        .toString())
                .sortOrder(media.getSortOrder())
                .id(media.getId())
                .build();
    }

    private int resolveSortOrder(Integer[] sortOrders, int index) {

        if (sortOrders != null
                && index < sortOrders.length
                && sortOrders[index] != null) {
            return sortOrders[index];
        }

        return index + 1;
    }

    private String safeFilename(String originalFilename) {

        String formatted = UtilService.formatMediaName(
                originalFilename == null ? "image" : originalFilename
        );

        if (formatted == null || formatted.isBlank()) {
            formatted = "image";
        }

        formatted = formatted.replace('\\', '/');
        formatted = formatted.substring(formatted.lastIndexOf('/') + 1);

        // Remove previously generated UUID prefixes.
        String uuidPrefix =
                "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}-";

        while (formatted.matches(uuidPrefix + ".*")) {
            formatted = formatted.replaceFirst(uuidPrefix, "");
        }

        return formatted.isBlank() ? "image" : formatted;
    }

    public static String calculateSHA256(MultipartFile file) {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(
                    "Cannot calculate a hash for an empty file"
            );
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(file.getBytes());

            StringBuilder result = new StringBuilder(hash.length * 2);

            for (byte value : hash) {
                result.append(String.format("%02x", value & 0xff));
            }

            return result.toString();

        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                    "Failed to calculate image hash",
                    e
            );
        }
    }

    /**
     * Deletes physical files only after the current database transaction
     * has committed. If there is no active transaction, deletes immediately.
     */
    private void deleteAfterCommit(String key) {

        if (key == null || key.isBlank()) {
            return;
        }

        deleteAfterCommit(Collections.singletonList(key));
    }

    private void deleteAfterCommit(List<String> keys) {

        if (keys == null || keys.isEmpty()) {
            return;
        }

        List<String> validKeys = keys.stream()
                .filter(Objects::nonNull)
                .filter(key -> !key.isBlank())
                .distinct()
                .toList();

        if (validKeys.isEmpty()) {
            return;
        }

        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {

            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            validKeys.forEach(MediaService.this::deleteQuietly);
                        }
                    }
            );

        } else {
            validKeys.forEach(this::deleteQuietly);
        }
    }

    private void deleteQuietly(String key) {

        if (key == null || key.isBlank()) {
            return;
        }

        try {
            mediaUtil.delete(key);
        } catch (Exception e) {
            log.error("Failed to delete media file {}", key, e);
        }
    }
}
