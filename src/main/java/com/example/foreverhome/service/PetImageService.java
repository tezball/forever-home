package com.example.foreverhome.service;

import com.example.foreverhome.domain.pet.Pet;
import com.example.foreverhome.domain.pet.PetImage;
import com.example.foreverhome.domain.profile.Foster;
import com.example.foreverhome.domain.profile.RescueOrganization;
import com.example.foreverhome.dto.pet.PetImageDto;
import com.example.foreverhome.exception.AccessDeniedException;
import com.example.foreverhome.exception.ResourceNotFoundException;
import com.example.foreverhome.repository.FosterRepository;
import com.example.foreverhome.repository.PetImageRepository;
import com.example.foreverhome.repository.PetRepository;
import com.example.foreverhome.repository.RescueOrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class PetImageService {

    private static final int MAX_IMAGES_PER_PET = 5;
    private static final String PET_IMAGES_FOLDER = "pets";
    private static final java.util.Set<String> ALLOWED_EXTENSIONS = java.util.Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp"
    );

    private final PetImageRepository petImageRepository;
    private final PetRepository petRepository;
    private final FosterRepository fosterRepository;
    private final RescueOrganizationRepository rescueOrganizationRepository;
    private final S3StorageService storageService;
    private final PetPhotoProcessor petPhotoProcessor;

    public PetImageService(PetImageRepository petImageRepository,
                           PetRepository petRepository,
                           FosterRepository fosterRepository,
                           RescueOrganizationRepository rescueOrganizationRepository,
                           S3StorageService storageService,
                           PetPhotoProcessor petPhotoProcessor) {
        this.petImageRepository = petImageRepository;
        this.petRepository = petRepository;
        this.fosterRepository = fosterRepository;
        this.rescueOrganizationRepository = rescueOrganizationRepository;
        this.storageService = storageService;
        this.petPhotoProcessor = petPhotoProcessor;
    }

    @Transactional(readOnly = true)
    public List<PetImageDto> getImagesForPet(UUID petId) {
        return petImageRepository.findByPetIdOrderByDisplayOrder(petId).stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<String> getImageUrlsForPet(UUID petId) {
        return petImageRepository.findByPetIdOrderByDisplayOrder(petId).stream()
                .map(image -> storageService.getPublicUrl(image.getS3Key()))
                .toList();
    }

    public PetImageDto uploadImage(UUID petId, UUID userId, MultipartFile file) {
        Pet pet = findPetOrThrow(petId);
        verifyOwnership(pet, userId);

        int currentCount = petImageRepository.countByPetId(petId);
        if (currentCount >= MAX_IMAGES_PER_PET) {
            throw new ImageLimitExceededException(
                    "Maximum number of images (" + MAX_IMAGES_PER_PET + ") reached for this pet"
            );
        }

        // Sanitize microchip ID and validate the original filename extension.
        // Stored pet photos are always web-sized JPEGs, so the key uses .jpg.
        String sanitizedMicrochipId = sanitizeMicrochipId(pet.getMicrochipId());
        getValidatedFileExtension(file.getOriginalFilename());
        storageService.assertValidUpload(file);

        byte[] webJpeg;
        try {
            webJpeg = petPhotoProcessor.toWebJpeg(file.getBytes());
        } catch (IOException e) {
            throw new S3StorageService.StorageException("Failed to read uploaded image", e);
        }

        int imageNumber = currentCount + 1;
        String s3Key = PET_IMAGES_FOLDER + "/" + sanitizedMicrochipId + "/" + imageNumber + ".jpg";
        storageService.storeBytes(webJpeg, s3Key);

        boolean isPrimary = currentCount == 0;
        int displayOrder = currentCount;

        PetImage image = PetImage.create(petId, s3Key, isPrimary, displayOrder);
        PetImage savedImage = petImageRepository.save(image);

        return toDto(savedImage);
    }

    /**
     * Sanitize microchip ID for use in S3 paths.
     * Removes any characters that could be used for path traversal attacks.
     */
    private String sanitizeMicrochipId(String microchipId) {
        if (microchipId == null || microchipId.isBlank()) {
            throw new IllegalArgumentException("Microchip ID cannot be null or empty");
        }
        // Only allow alphanumeric characters and hyphens
        String sanitized = microchipId.replaceAll("[^a-zA-Z0-9-]", "");
        if (sanitized.isBlank()) {
            throw new IllegalArgumentException("Microchip ID contains no valid characters");
        }
        return sanitized;
    }

    /**
     * Get and validate file extension against allowed image types.
     * Returns a safe, lowercase extension from the allowlist.
     */
    private String getValidatedFileExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return ".jpg"; // Default extension
        }
        String extension = filename.substring(filename.lastIndexOf(".")).toLowerCase();
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException(
                    "Invalid file type. Allowed types: " + String.join(", ", ALLOWED_EXTENSIONS)
            );
        }
        return extension;
    }

    public void deleteImage(UUID imageId, UUID userId) {
        PetImage image = findImageOrThrow(imageId);
        Pet pet = findPetOrThrow(image.getPetId());
        verifyOwnership(pet, userId);

        // Delete from S3 using the key directly
        storageService.deleteFile(image.getS3Key());

        boolean wasPrimary = image.isPrimary();
        UUID petId = image.getPetId();

        // Delete from database
        petImageRepository.delete(image);

        // If deleted image was primary, set the first remaining image as primary
        if (wasPrimary) {
            List<PetImage> remainingImages = petImageRepository.findByPetIdOrderByDisplayOrder(petId);
            if (!remainingImages.isEmpty()) {
                PetImage newPrimary = remainingImages.getFirst();
                newPrimary.setPrimary(true);
                petImageRepository.save(newPrimary);
            }
        }

        // Reorder remaining images
        reorderImages(petId);
    }

    public PetImageDto setPrimaryImage(UUID imageId, UUID userId) {
        PetImage image = findImageOrThrow(imageId);
        Pet pet = findPetOrThrow(image.getPetId());
        verifyOwnership(pet, userId);

        // Clear current primary
        petImageRepository.clearPrimaryByPetId(image.getPetId());

        // Set new primary
        image.setPrimary(true);
        PetImage savedImage = petImageRepository.save(image);

        return toDto(savedImage);
    }

    public List<PetImageDto> reorderImages(UUID petId, UUID userId, List<UUID> imageIds) {
        Pet pet = findPetOrThrow(petId);
        verifyOwnership(pet, userId);

        List<PetImage> images = petImageRepository.findByPetIdOrderByDisplayOrder(petId);

        if (images.size() != imageIds.size()) {
            throw new IllegalArgumentException("Image count mismatch");
        }

        for (int i = 0; i < imageIds.size(); i++) {
            UUID imageId = imageIds.get(i);
            PetImage image = images.stream()
                    .filter(img -> img.getId().equals(imageId))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("PetImage", imageId));
            image.setDisplayOrder(i);
            petImageRepository.save(image);
        }

        return petImageRepository.findByPetIdOrderByDisplayOrder(petId).stream()
                .map(this::toDto)
                .toList();
    }

    private void reorderImages(UUID petId) {
        List<PetImage> images = petImageRepository.findByPetIdOrderByDisplayOrder(petId);
        for (int i = 0; i < images.size(); i++) {
            PetImage image = images.get(i);
            if (image.getDisplayOrder() != i) {
                image.setDisplayOrder(i);
                petImageRepository.save(image);
            }
        }
    }

    private PetImageDto toDto(PetImage image) {
        return PetImageDto.from(image, storageService::getPublicUrl);
    }

    private Pet findPetOrThrow(UUID petId) {
        return petRepository.findById(petId)
                .orElseThrow(() -> new ResourceNotFoundException("Pet", petId));
    }

    private PetImage findImageOrThrow(UUID imageId) {
        return petImageRepository.findById(imageId)
                .orElseThrow(() -> new ResourceNotFoundException("PetImage", imageId));
    }

    private void verifyOwnership(Pet pet, UUID userId) {
        // For rescue-owned pets (no foster), verify rescue organization ownership
        if (pet.isRescueOwned()) {
            RescueOrganization rescueOrg = rescueOrganizationRepository.findByUserId(userId)
                    .orElseThrow(() -> new AccessDeniedException("You do not have permission to modify images for this pet"));

            if (!pet.getRescueOrgId().equals(rescueOrg.getId())) {
                throw new AccessDeniedException("You do not have permission to modify images for this pet");
            }
            return;
        }

        // For foster-registered pets, verify foster ownership
        Foster foster = fosterRepository.findByUserId(userId)
                .orElseThrow(() -> new AccessDeniedException("You do not have permission to modify images for this pet"));

        if (!pet.getFosterId().equals(foster.getId())) {
            throw new AccessDeniedException("You do not have permission to modify images for this pet");
        }
    }

    public static class ImageLimitExceededException extends RuntimeException {
        public ImageLimitExceededException(String message) {
            super(message);
        }
    }
}
