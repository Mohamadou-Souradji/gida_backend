package com.gidajari.controller;

import com.gidajari.dto.Requetes.LangueRequest;
import com.gidajari.dto.Requetes.RetraitRequest;
import com.gidajari.dto.Vues.CompteVue;
import com.gidajari.entity.NotificationLog;
import com.gidajari.entity.User;
import com.gidajari.security.CurrentUserProvider;
import com.gidajari.service.CompteService;
import com.gidajari.service.NotificationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Compte de l'utilisateur connecte : informations, solde, retrait, langue, notifications. */
@RestController
@RequestMapping("/api/compte")
@RequiredArgsConstructor
public class CompteController {

    private final CurrentUserProvider currentUserProvider;
    private final CompteService compteService;
    private final NotificationService notificationService;
    private final com.gidajari.repository.MessageRepository messageRepository;
    private final com.gidajari.service.DocumentsService documentsService;
    private final com.gidajari.service.AccueilService accueilService;
    private final com.gidajari.repository.UserRepository userRepository;

    /** AP-01, AP-02, AP-03 : bienvenue, premiers pas, jauge, actions du profil, ce qui attend. */
    @GetMapping("/accueil")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public com.gidajari.service.AccueilService.Accueil accueil() {
        return accueilService.accueil(currentUserProvider.getCurrentUser());
    }

    /** L'ecran de bienvenue a ete vu : il ne revient plus. */
    @PostMapping("/accueil/vu")
    public ResponseEntity<Void> accueilVu() {
        accueilService.marquerVu(currentUserProvider.getCurrentUser());
        return ResponseEntity.noContent().build();
    }

    /** Photo ou logo, quartier, ville, pays de residence (AP-04, jauge C5). Champs absents = inchanges. */
    @PatchMapping("/profil-commun")
    public CompteVue profilCommun(@Valid @RequestBody com.gidajari.dto.Vues.ProfilCommunRequest req) {
        User u = currentUserProvider.getCurrentUser();
        if (req.photoUrl() != null) {
            u.setPhotoUrl(req.photoUrl().isBlank() ? null : req.photoUrl().trim());
        }
        if (req.ville() != null) {
            u.setVille(req.ville().isBlank() ? null : req.ville().trim());
        }
        if (req.quartier() != null) {
            u.setQuartier(req.quartier().isBlank() ? null : req.quartier().trim());
        }
        if (req.paysResidence() != null) {
            u.setPaysResidence(req.paysResidence().isBlank() ? null : req.paysResidence().trim());
        }
        return vue(userRepository.save(u));
    }

    @GetMapping("/moi")
    public CompteVue moi() {
        return vue(currentUserProvider.getCurrentUser());
    }

    @PatchMapping("/langue")
    public CompteVue changerLangue(@Valid @RequestBody LangueRequest req) {
        return vue(compteService.changerLangue(currentUserProvider.getCurrentUser(), req.langue()));
    }

    /** Retrait du solde Gida Jari vers un numero Mobile Money. */
    @PostMapping("/retrait")
    public CompteVue retirer(@Valid @RequestBody RetraitRequest req) {
        User u = compteService.retirer(currentUserProvider.getCurrentUser(), req.operateur(), req.numero(), req.montantFcfa());
        return vue(u);
    }

    @GetMapping("/notifications")
    public List<NotificationLog> notifications() {
        return notificationService.mesNotifications(currentUserProvider.getCurrentUserId());
    }

    @PostMapping("/notifications/lues")
    public ResponseEntity<Void> marquerLues() {
        notificationService.marquerToutesLues(currentUserProvider.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    private CompteVue vue(User u) {
        return new CompteVue(u.getId(), u.getPhone(), u.getEmail(), u.getProfileType() != null ? u.getProfileType().name() : null,
                u.getKycLevel().name(), u.getWalletBalance(), u.getProfileScore(), u.getLanguePreferee(),
                currentUserProvider.estAdmin(), currentUserProvider.roleAdmin(), notificationService.nombreNonLues(u.getId()),
                com.gidajari.dto.Fiches.nom(u), com.gidajari.dto.Fiches.badges(u), messageRepository.nonLusPour(u.getId()),
                documentsService.courantes().getVersion(), !documentsService.aAccepteCourantes(u),
                u.getPhotoUrl(), u.getVille(), u.getQuartier(), u.getPaysResidence(),
                com.gidajari.service.AccueilService.espaceDe(u.getProfileType()), accueilService.jauge(u).pourcentage(),
                u.getNomResponsable());
    }
}
