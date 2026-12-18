package com.gidajari.controller;

import com.gidajari.dto.Documents.*;
import com.gidajari.entity.User;
import com.gidajari.entity.enums.AvenantType;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.AdminJournalService;
import com.gidajari.service.DocumentsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Contrats (DC-01), avenants (DC-03), proces-verbaux (DC-04) et conditions generales (DC-07).
 * Seules les parties d'un chantier lisent ses documents ; l'administration lit tout (journalise).
 */
@RestController
@RequiredArgsConstructor
public class DocumentsController {

    private final DocumentsService documentsService;
    private final CurrentUserProvider currentUserProvider;
    private final AdminJournalService journal;

    public record AccepterConditionsRequest(@Size(max = 20) String version) {}

    public record AvenantRequest(@NotNull AvenantType type, @NotBlank @Size(max = 2000) String motif,
                                 String etapeId, @Size(max = 200) String libelle, @Positive Long montantFcfa,
                                 @Positive Integer dureeJours, @Size(max = 80) String nouveauDelai) {}

    public record RefusRequest(@Size(max = 2000) String motif) {}

    public record ReceptionRequest(@Size(max = 30) List<@Size(max = 500) String> reserves,
                                   @Min(1) @Max(365) Integer delaiLeveeJours) {}

    // ----------------------------------------------------------------- Conditions generales

    @GetMapping("/api/public/conditions-generales")
    public ConditionsVue conditions() {
        return documentsService.vueCourantes();
    }

    @GetMapping("/api/public/conditions-generales/{version}")
    public ConditionsVue conditionsVersion(@PathVariable String version) {
        return documentsService.vueVersion(version);
    }

    @PostMapping("/api/compte/conditions-generales/accepter")
    public ConditionsVue accepterConditions(@Valid @RequestBody(required = false) AccepterConditionsRequest req) {
        documentsService.accepterConditions(currentUserProvider.getCurrentUser(), req != null ? req.version() : null);
        return documentsService.vueCourantes();
    }

    // ----------------------------------------------------------------- Documents d'un chantier

    @GetMapping("/api/chantiers/{id}/documents")
    public DocumentsChantier documents(@PathVariable String id) {
        return documentsService.documents(id, currentUserProvider.getCurrentUser());
    }

    @GetMapping("/api/contrats/{id}")
    public ContratVue contrat(@PathVariable String id) {
        return documentsService.contrat(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/api/contrats/{id}/accepter")
    public ContratVue accepterContrat(@PathVariable String id) {
        return documentsService.accepterContrat(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/api/contrats/{id}/avenants")
    public AvenantVue proposerAvenant(@PathVariable String id, @Valid @RequestBody AvenantRequest r) {
        return documentsService.proposerAvenant(id, currentUserProvider.getCurrentUser(), r.type(), r.motif(),
                r.etapeId(), r.libelle(), r.montantFcfa(), r.dureeJours(), r.nouveauDelai());
    }

    @PostMapping("/api/avenants/{id}/accepter")
    public AvenantVue accepterAvenant(@PathVariable String id) {
        return documentsService.accepterAvenant(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/api/avenants/{id}/refuser")
    public AvenantVue refuserAvenant(@PathVariable String id, @Valid @RequestBody(required = false) RefusRequest r) {
        return documentsService.refuserAvenant(id, currentUserProvider.getCurrentUser(), r != null ? r.motif() : null);
    }

    @PostMapping("/api/avenants/{id}/retirer")
    public AvenantVue retirerAvenant(@PathVariable String id) {
        return documentsService.retirerAvenant(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/api/chantiers/{id}/reception")
    public ProcesVerbalVue reception(@PathVariable String id, @Valid @RequestBody(required = false) ReceptionRequest r) {
        return documentsService.receptionner(id, currentUserProvider.getCurrentUser(),
                r != null ? r.reserves() : null, r != null ? r.delaiLeveeJours() : null);
    }

    @GetMapping("/api/proces-verbaux/{id}")
    public ProcesVerbalVue procesVerbal(@PathVariable String id) {
        return documentsService.procesVerbal(id, currentUserProvider.getCurrentUser());
    }

    @PostMapping("/api/proces-verbaux/{id}/lever-reserves")
    public ProcesVerbalVue leverReserves(@PathVariable String id) {
        return documentsService.leverReserves(id, currentUserProvider.getCurrentUser());
    }

    // ----------------------------------------------------------------- Administration

    @GetMapping("/api/admin/contrats/{id}")
    public ContratVue contratAdmin(@PathVariable String id) {
        User admin = currentUserProvider.getCurrentUser();
        journal.journaliser(admin, "CONTRAT_LU", "Contrat", id, null);
        return documentsService.contratAdmin(id, admin);
    }
}
