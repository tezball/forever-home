package com.example.foreverhome.dto.pet;

import com.example.foreverhome.domain.pet.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PetDto(
        UUID id,
        String name,
        Species species,
        Breed breed,
        int age,
        AgeUnit ageUnit,
        PetSex sex,
        PetSize size,
        String microchipId,
        String description,
        String healthNotes,
        PetStatus status,
        UUID fosterId,
        UUID rescueOrgId,
        Instant createdAt,
        List<String> imageUrls,
        Boolean canSignOff,
        String holdReason,
        boolean vetApproved,
        boolean rescueApproved
) {
    public static PetDto from(Pet pet) {
        return from(pet, List.of(), null, null);
    }

    public static PetDto from(Pet pet, List<String> imageUrls) {
        return from(pet, imageUrls, null, null);
    }

    public static PetDto from(Pet pet, List<String> imageUrls, String holdReason) {
        return from(pet, imageUrls, null, holdReason);
    }

    /**
     * Create a PetDto with canSignOff flag for vet lookups.
     */
    public static PetDto fromForVet(Pet pet, List<String> imageUrls, boolean canSignOff) {
        return from(pet, imageUrls, canSignOff, null);
    }

    private static PetDto from(Pet pet, List<String> imageUrls, Boolean canSignOff, String holdReason) {
        return new PetDto(
                pet.getId(),
                pet.getName(),
                pet.getSpecies(),
                pet.getBreed(),
                pet.getAge(),
                pet.getAgeUnit(),
                pet.getSex(),
                pet.getSize(),
                pet.getMicrochipId(),
                pet.getDescription(),
                pet.getHealthNotes(),
                pet.getStatus(),
                pet.getFosterId(),
                pet.getRescueOrgId(),
                pet.getCreatedAt(),
                imageUrls,
                canSignOff,
                holdReason,
                pet.isVetApproved(),
                pet.isRescueApproved()
        );
    }
}
