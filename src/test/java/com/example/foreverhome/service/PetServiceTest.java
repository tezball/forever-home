package com.example.foreverhome.service;

import com.example.foreverhome.domain.pet.*;
import com.example.foreverhome.domain.profile.Foster;
import com.example.foreverhome.domain.profile.RescueOrganization;
import com.example.foreverhome.domain.user.User;
import com.example.foreverhome.domain.user.UserRole;
import com.example.foreverhome.exception.DuplicateMicrochipException;
import com.example.foreverhome.dto.pet.CreatePetRequest;
import com.example.foreverhome.dto.pet.PetDto;
import com.example.foreverhome.dto.pet.UpdatePetRequest;
import com.example.foreverhome.exception.AccessDeniedException;
import com.example.foreverhome.exception.InvalidStatusTransitionException;
import com.example.foreverhome.exception.ResourceNotFoundException;
import com.example.foreverhome.repository.FosterRepository;
import com.example.foreverhome.repository.PetImageRepository;
import com.example.foreverhome.repository.PetRepository;
import com.example.foreverhome.repository.PetStatusHistoryRepository;
import com.example.foreverhome.repository.RescueOrganizationRepository;
import com.example.foreverhome.repository.VetRepository;
import com.example.foreverhome.repository.VetSignOffRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("PetService")
class PetServiceTest {

    @Mock
    private PetRepository petRepository;

    @Mock
    private PetImageRepository petImageRepository;

    @Mock
    private FosterRepository fosterRepository;

    @Mock
    private RescueOrganizationRepository rescueOrganizationRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private VetApprovalService vetApprovalService;

    @Mock
    private PetStatusHistoryRepository statusHistoryRepository;

    @Mock
    private MetricsService metricsService;

    @Mock
    private S3StorageService storageService;

    @Mock
    private VetRepository vetRepository;

    @Mock
    private VetSignOffRepository vetSignOffRepository;

    private PetService petService;

    @BeforeEach
    void setUp() {
        petService = new PetService(petRepository, petImageRepository, fosterRepository, rescueOrganizationRepository, notificationService, vetApprovalService, statusHistoryRepository, metricsService, storageService, vetRepository, vetSignOffRepository);
    }

    @Nested
    @DisplayName("createPet")
    class CreatePet {

        @Test
        @DisplayName("given valid pet data from foster, when create, then creates pet in draft status")
        void givenValidPetDataFromFoster_whenCreate_thenCreatesPetInDraftStatus() {
            // Given
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            Foster foster = Foster.create(userId, "John", "Doe", "555-1234", null);
            // Use reflection to set the foster's id since it's set internally
            try {
                java.lang.reflect.Field idField = Foster.class.getDeclaredField("id");
                idField.setAccessible(true);
                idField.set(foster, fosterId);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }

            CreatePetRequest request = new CreatePetRequest(
                    "Buddy",
                    Species.DOG,
                    Breed.GOLDEN_RETRIEVER,
                    3,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "CHIP123456",
                    "Friendly and energetic",
                    null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.createPet(userId, request);

            // Then
            assertThat(result).isNotNull();
            assertThat(result.name()).isEqualTo("Buddy");
            assertThat(result.status()).isEqualTo(PetStatus.DRAFT);

            ArgumentCaptor<Pet> petCaptor = ArgumentCaptor.forClass(Pet.class);
            verify(petRepository).save(petCaptor.capture());
            Pet savedPet = petCaptor.getValue();
            assertThat(savedPet.getFosterId()).isEqualTo(fosterId);
            assertThat(savedPet.getStatus()).isEqualTo(PetStatus.DRAFT);
        }

        @Test
        @DisplayName("given user without foster profile, when create, then throws ResourceNotFoundException")
        void givenUserWithoutFosterProfile_whenCreate_thenThrowsResourceNotFoundException() {
            // Given
            UUID userId = UUID.randomUUID();
            CreatePetRequest request = new CreatePetRequest(
                    "Buddy",
                    Species.DOG,
                    Breed.GOLDEN_RETRIEVER,
                    3,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "CHIP123456",
                    "Friendly and energetic",
                    null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.empty());

            // When/Then
            assertThatThrownBy(() -> petService.createPet(userId, request))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Foster profile not found");
        }
    }

    @Nested
    @DisplayName("getPet")
    class GetPet {

        @Test
        @DisplayName("given existing pet id, when get, then returns pet")
        void givenExistingPetId_whenGet_thenReturnsPet() {
            // Given
            UUID petId = UUID.randomUUID();
            Pet pet = createTestPet();
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));

            // When
            PetDto result = petService.getPet(petId);

            // Then
            assertThat(result).isNotNull();
            assertThat(result.name()).isEqualTo("Buddy");
        }

        @Test
        @DisplayName("given non-existent pet id, when get, then throws ResourceNotFoundException")
        void givenNonExistentPetId_whenGet_thenThrowsResourceNotFoundException() {
            // Given
            UUID petId = UUID.randomUUID();
            when(petRepository.findById(petId)).thenReturn(Optional.empty());

            // When/Then
            assertThatThrownBy(() -> petService.getPet(petId))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Pet");
        }
    }

    @Nested
    @DisplayName("getAvailablePets")
    class GetAvailablePets {

        @Test
        @DisplayName("when get available, then returns only available status pets")
        void whenGetAvailable_thenReturnsOnlyAvailableStatusPets() {
            // Given
            Pet pet1 = createTestPet();
            pet1.submitForReview(UUID.randomUUID());
            pet1.acceptByRescue();
            pet1.markModerated(ModerationStatus.APPROVED, null);
            pet1.signOffByVet();

            when(petRepository.findAllPubliclyVisible()).thenReturn(List.of(pet1));

            // When
            List<PetDto> result = petService.getAvailablePets();

            // Then
            assertThat(result).hasSize(1);
            verify(petRepository).findAllPubliclyVisible();
        }
    }

    @Nested
    @DisplayName("updatePet")
    class UpdatePet {

        @Test
        @DisplayName("given pet in draft status and owner is foster, when update, then updates pet")
        void givenPetInDraftStatusAndOwnerIsFoster_whenUpdate_thenUpdatesPet() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            Foster foster = createTestFoster(userId, fosterId);
            Pet pet = Pet.create(
                    fosterId, "Buddy", Species.DOG, Breed.GOLDEN_RETRIEVER,
                    3, AgeUnit.YEARS, PetSex.MALE, PetSize.LARGE,
                    "CHIP123456", "Description", null
            );
            UpdatePetRequest request = new UpdatePetRequest(
                    "Max",
                    null, null, null, null, null, null, null,
                    "Updated description", null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.updatePet(petId, userId, request);

            // Then
            assertThat(result.name()).isEqualTo("Max");
            assertThat(result.description()).isEqualTo("Updated description");
        }

        @Test
        @DisplayName("given pet not owned by foster, when update, then throws AccessDeniedException")
        void givenPetNotOwnedByFoster_whenUpdate_thenThrowsAccessDeniedException() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            UUID differentFosterId = UUID.randomUUID();
            Foster foster = createTestFoster(userId, fosterId);
            Pet pet = Pet.create(
                    differentFosterId, "Buddy", Species.DOG, Breed.GOLDEN_RETRIEVER,
                    3, AgeUnit.YEARS, PetSex.MALE, PetSize.LARGE,
                    "CHIP123456", "Description", null
            );
            UpdatePetRequest request = new UpdatePetRequest(
                    "Max", null, null, null, null, null, null, null, null, null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));

            // When/Then
            assertThatThrownBy(() -> petService.updatePet(petId, userId, request))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }

    @Nested
    @DisplayName("submitForReview")
    class SubmitForReview {

        @Test
        @DisplayName("given pet in draft status, when submit, then status changes to pending rescue")
        void givenPetInDraftStatus_whenSubmit_thenStatusChangesToPendingRescue() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            Foster foster = createTestFoster(userId, fosterId);
            Pet pet = Pet.create(
                    fosterId, "Buddy", Species.DOG, Breed.GOLDEN_RETRIEVER,
                    3, AgeUnit.YEARS, PetSex.MALE, PetSize.LARGE,
                    "CHIP123456", "Description", null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.submitForReview(petId, userId, rescueOrgId);

            // Then
            assertThat(result.status()).isEqualTo(PetStatus.PENDING_RESCUE);
            verify(notificationService).notifyRescueOrgPetSubmitted(eq(rescueOrgId), any());
        }

        @Test
        @DisplayName("given pet not in draft status, when submit, then throws InvalidStatusTransitionException")
        void givenPetNotInDraftStatus_whenSubmit_thenThrowsInvalidStatusTransitionException() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            Foster foster = createTestFoster(userId, fosterId);
            Pet pet = Pet.create(
                    fosterId, "Buddy", Species.DOG, Breed.GOLDEN_RETRIEVER,
                    3, AgeUnit.YEARS, PetSex.MALE, PetSize.LARGE,
                    "CHIP123456", "Description", null
            );
            pet.submitForReview(rescueOrgId); // Now in PENDING_RESCUE
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));

            // When/Then
            assertThatThrownBy(() -> petService.submitForReview(petId, userId, rescueOrgId))
                    .isInstanceOf(InvalidStatusTransitionException.class);
        }
    }

    @Nested
    @DisplayName("acceptByRescue")
    class AcceptByRescue {

        @Test
        @DisplayName("given pet in pending rescue status, when accept, then status changes to pending vet")
        void givenPetInPendingRescueStatus_whenAccept_thenStatusChangesToPendingVet() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            UUID rescueUserId = UUID.randomUUID();
            Pet pet = createTestPet();
            pet.submitForReview(rescueOrgId);
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.acceptByRescue(petId, rescueOrgId, rescueUserId);

            // Then
            assertThat(result.status()).isEqualTo(PetStatus.PENDING_VET);
            assertThat(result.rescueApproved()).isTrue();
        }
    }

    @Nested
    @DisplayName("approval badges")
    class ApprovalBadges {

        @Test
        @DisplayName("draft pet can be approved by a registered rescue without changing listing")
        void draftPetCanBeApprovedByRescue() {
            UUID petId = UUID.randomUUID();
            UUID rescueUserId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            Pet pet = createTestPet();
            RescueOrganization rescueOrg = createTestRescueOrg(rescueUserId, rescueOrgId, false);

            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(rescueOrganizationRepository.findByUserId(rescueUserId)).thenReturn(Optional.of(rescueOrg));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));
            when(petImageRepository.findByPetIdOrderByDisplayOrder(any())).thenReturn(List.of());

            PetDto result = petService.approveByRescueOrg(petId, rescueUserId);

            assertThat(result.status()).isEqualTo(PetStatus.DRAFT);
            assertThat(result.rescueApproved()).isTrue();
            assertThat(result.vetApproved()).isFalse();
        }

        @Test
        @DisplayName("draft pet can be approved by a registered vet without leaving the listing")
        void draftPetCanBeApprovedByVet() {
            UUID petId = UUID.randomUUID();
            UUID vetUserId = UUID.randomUUID();
            Pet pet = createTestPet();
            com.example.foreverhome.domain.profile.Vet vet =
                    com.example.foreverhome.domain.profile.Vet.create(
                            vetUserId, "Clinic", "LIC-1", "555-0000", null, "Registered vet", null);
            try {
                java.lang.reflect.Field idField = vet.getClass().getDeclaredField("id");
                idField.setAccessible(true);
                idField.set(vet, UUID.randomUUID());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }

            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(vetRepository.findByUserId(vetUserId)).thenReturn(Optional.of(vet));
            when(vetSignOffRepository.existsByPetId(petId)).thenReturn(false);
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            PetDto result = petService.approveByVet(petId, vetUserId);

            assertThat(result.status()).isEqualTo(PetStatus.DRAFT);
            assertThat(result.vetApproved()).isTrue();
            assertThat(result.rescueApproved()).isFalse();
        }
    }

    @Nested
    @DisplayName("declineByRescue")
    class DeclineByRescue {

        @Test
        @DisplayName("given pet in pending rescue status, when decline, then status returns to draft")
        void givenPetInPendingRescueStatus_whenDecline_thenStatusReturnsToDraft() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            UUID rescueUserId = UUID.randomUUID();
            Pet pet = createTestPet();
            pet.submitForReview(rescueOrgId);
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.declineByRescue(petId, rescueOrgId, rescueUserId, "Not suitable");

            // Then
            assertThat(result.status()).isEqualTo(PetStatus.DRAFT);
        }
    }

    @Nested
    @DisplayName("withdrawPet")
    class WithdrawPet {

        @Test
        @DisplayName("given pet in any non-terminal status, when withdraw, then status becomes withdrawn")
        void givenPetInAnyNonTerminalStatus_whenWithdraw_thenStatusBecomesWithdrawn() {
            // Given
            UUID petId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID fosterId = UUID.randomUUID();
            Foster foster = createTestFoster(userId, fosterId);
            Pet pet = Pet.create(
                    fosterId, "Buddy", Species.DOG, Breed.GOLDEN_RETRIEVER,
                    3, AgeUnit.YEARS, PetSex.MALE, PetSize.LARGE,
                    "CHIP123456", "Description", null
            );
            when(fosterRepository.findByUserId(userId)).thenReturn(Optional.of(foster));
            when(petRepository.findById(petId)).thenReturn(Optional.of(pet));
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.withdrawPet(petId, userId);

            // Then
            assertThat(result.status()).isEqualTo(PetStatus.WITHDRAWN);
        }
    }

    @Nested
    @DisplayName("findByMicrochip")
    class FindByMicrochip {

        @Test
        @DisplayName("given existing microchip and verified vet, when lookup, then returns pet")
        void givenExistingMicrochipAndVerifiedVet_whenLookup_thenReturnsPet() {
            // Given
            String microchip = "CHIP123456";
            Pet pet = createTestPet();
            when(petRepository.findByMicrochipId(microchip)).thenReturn(Optional.of(pet));

            // When
            PetDto result = petService.findByMicrochip(microchip);

            // Then
            assertThat(result).isNotNull();
            assertThat(result.microchipId()).isEqualTo(microchip);
        }

        @Test
        @DisplayName("given non-existent microchip, when lookup, then throws ResourceNotFoundException")
        void givenNonExistentMicrochip_whenLookup_thenThrowsResourceNotFoundException() {
            // Given
            String microchip = "NONEXISTENT";
            when(petRepository.findByMicrochipId(microchip)).thenReturn(Optional.empty());

            // When/Then
            assertThatThrownBy(() -> petService.findByMicrochip(microchip))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("createPetForRescue")
    class CreatePetForRescue {

        @Test
        @DisplayName("given valid pet data from verified rescue org, when create, then creates pet in pending_vet status")
        void givenValidPetDataFromVerifiedRescueOrg_whenCreate_thenCreatesPetInPendingVetStatus() {
            // Given
            UUID userId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            RescueOrganization rescueOrg = createTestRescueOrg(userId, rescueOrgId, true);

            CreatePetRequest request = new CreatePetRequest(
                    "Max",
                    Species.DOG,
                    Breed.LABRADOR,
                    2,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "RESCUE123456",
                    "Friendly rescue dog",
                    null
            );
            when(rescueOrganizationRepository.findByUserId(userId)).thenReturn(Optional.of(rescueOrg));
            when(petRepository.existsByMicrochipId("RESCUE123456")).thenReturn(false);
            when(petRepository.save(any(Pet.class))).thenAnswer(inv -> inv.getArgument(0));

            // When
            PetDto result = petService.createPetForRescue(userId, request);

            // Then
            assertThat(result).isNotNull();
            assertThat(result.name()).isEqualTo("Max");
            assertThat(result.status()).isEqualTo(PetStatus.PENDING_VET);

            ArgumentCaptor<Pet> petCaptor = ArgumentCaptor.forClass(Pet.class);
            verify(petRepository).save(petCaptor.capture());
            Pet savedPet = petCaptor.getValue();
            assertThat(savedPet.getFosterId()).isNull(); // No foster for rescue-owned pets
            assertThat(savedPet.getRescueOrgId()).isEqualTo(rescueOrgId);
            assertThat(savedPet.getStatus()).isEqualTo(PetStatus.PENDING_VET);
            assertThat(savedPet.isRescueOwned()).isTrue();
        }

        @Test
        @DisplayName("given unverified rescue org, when create, then throws AccessDeniedException")
        void givenUnverifiedRescueOrg_whenCreate_thenThrowsAccessDeniedException() {
            // Given
            UUID userId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            RescueOrganization rescueOrg = createTestRescueOrg(userId, rescueOrgId, false); // Not verified

            CreatePetRequest request = new CreatePetRequest(
                    "Max",
                    Species.DOG,
                    Breed.LABRADOR,
                    2,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "RESCUE123456",
                    "Friendly rescue dog",
                    null
            );
            when(rescueOrganizationRepository.findByUserId(userId)).thenReturn(Optional.of(rescueOrg));

            // When/Then
            assertThatThrownBy(() -> petService.createPetForRescue(userId, request))
                    .isInstanceOf(AccessDeniedException.class)
                    .hasMessageContaining("verified");
        }

        @Test
        @DisplayName("given user without rescue org profile, when create, then throws ResourceNotFoundException")
        void givenUserWithoutRescueOrgProfile_whenCreate_thenThrowsResourceNotFoundException() {
            // Given
            UUID userId = UUID.randomUUID();
            CreatePetRequest request = new CreatePetRequest(
                    "Max",
                    Species.DOG,
                    Breed.LABRADOR,
                    2,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "RESCUE123456",
                    "Friendly rescue dog",
                    null
            );
            when(rescueOrganizationRepository.findByUserId(userId)).thenReturn(Optional.empty());

            // When/Then
            assertThatThrownBy(() -> petService.createPetForRescue(userId, request))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("Rescue organization profile not found");
        }

        @Test
        @DisplayName("given duplicate microchip, when create, then throws DuplicateMicrochipException")
        void givenDuplicateMicrochip_whenCreate_thenThrowsDuplicateMicrochipException() {
            // Given
            UUID userId = UUID.randomUUID();
            UUID rescueOrgId = UUID.randomUUID();
            RescueOrganization rescueOrg = createTestRescueOrg(userId, rescueOrgId, true);

            CreatePetRequest request = new CreatePetRequest(
                    "Max",
                    Species.DOG,
                    Breed.LABRADOR,
                    2,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "EXISTING_CHIP",
                    "Friendly rescue dog",
                    null
            );
            when(rescueOrganizationRepository.findByUserId(userId)).thenReturn(Optional.of(rescueOrg));
            when(petRepository.existsByMicrochipId("EXISTING_CHIP")).thenReturn(true);

            // When/Then
            assertThatThrownBy(() -> petService.createPetForRescue(userId, request))
                    .isInstanceOf(DuplicateMicrochipException.class);
        }
    }

    @Nested
    @DisplayName("Pet.isRescueOwned")
    class PetIsRescueOwned {

        @Test
        @DisplayName("given foster-created pet, when isRescueOwned, then returns false")
        void givenFosterCreatedPet_whenIsRescueOwned_thenReturnsFalse() {
            // Given
            Pet pet = createTestPet();

            // When/Then
            assertThat(pet.isRescueOwned()).isFalse();
            assertThat(pet.getFosterId()).isNotNull();
        }

        @Test
        @DisplayName("given rescue-created pet, when isRescueOwned, then returns true")
        void givenRescueCreatedPet_whenIsRescueOwned_thenReturnsTrue() {
            // Given
            Pet pet = Pet.createForRescue(
                    UUID.randomUUID(),
                    "Max",
                    Species.DOG,
                    Breed.LABRADOR,
                    2,
                    AgeUnit.YEARS,
                    PetSex.MALE,
                    PetSize.LARGE,
                    "RESCUE123456",
                    "Friendly rescue dog",
                    null
            );

            // When/Then
            assertThat(pet.isRescueOwned()).isTrue();
            assertThat(pet.getFosterId()).isNull();
            assertThat(pet.getRescueOrgId()).isNotNull();
            assertThat(pet.getStatus()).isEqualTo(PetStatus.PENDING_VET);
        }
    }

    private Pet createTestPet() {
        return Pet.create(
                UUID.randomUUID(),
                "Buddy",
                Species.DOG,
                Breed.GOLDEN_RETRIEVER,
                3,
                AgeUnit.YEARS,
                PetSex.MALE,
                PetSize.LARGE,
                "CHIP123456",
                "A friendly dog",
                null
        );
    }

    private Foster createTestFoster(UUID userId, UUID fosterId) {
        Foster foster = Foster.create(userId, "John", "Doe", "555-1234", null);
        // Use reflection to set the foster's id since it's set internally
        try {
            java.lang.reflect.Field idField = Foster.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(foster, fosterId);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return foster;
    }

    private RescueOrganization createTestRescueOrg(UUID userId, UUID rescueOrgId, boolean verified) {
        RescueOrganization rescueOrg = RescueOrganization.create(
                userId, "Test Rescue", "555-1234", "http://test.com",
                "A great rescue", "John Doe", "john@test.com", null, null
        );
        // Use reflection to set the id and verified fields
        try {
            java.lang.reflect.Field idField = RescueOrganization.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(rescueOrg, rescueOrgId);

            java.lang.reflect.Field verifiedField = RescueOrganization.class.getDeclaredField("verified");
            verifiedField.setAccessible(true);
            verifiedField.set(rescueOrg, verified);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return rescueOrg;
    }
}
