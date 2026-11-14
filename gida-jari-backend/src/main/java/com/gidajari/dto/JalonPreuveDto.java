package com.gidajari.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Soumission de preuve photo geolocalisee GPS pour la validation d'un jalon (profil Artisan). */
public record JalonPreuveDto(
        @NotBlank String jalonId,
        @NotBlank String photoUrl,
        /** Facultatives (RG-25) : sans position, la preuve part avec la mention "Position non fournie". */
        Double latitude,
        Double longitude
) {}
