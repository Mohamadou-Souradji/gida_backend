package com.gidajari.dto;

import com.gidajari.entity.*;
import com.gidajari.entity.enums.DisponibiliteStatus;
import com.gidajari.entity.enums.KycLevel;
import org.hibernate.Hibernate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ce que les autres voient d'un utilisateur : nom, badges de verification (D-08), note
 * ("Nouveau sur Gida Jari" sans avis, RG-48), disponibilite (RG-46). Jamais le telephone :
 * il ne s'affiche qu'apres l'acceptation d'un devis (RG-34).
 */
public final class Fiches {

    private Fiches() {
    }

    public static final String TELEPHONE_VERIFIE = "TELEPHONE_VERIFIE";
    public static final String IDENTITE_VERIFIEE = "IDENTITE_VERIFIEE";
    public static final String PROFESSIONNEL_VERIFIE = "PROFESSIONNEL_VERIFIE";

    /** Les trois badges affiches a la place des niveaux techniques (D-08, RG-08). */
    public static List<String> badges(User u) {
        List<String> b = new ArrayList<>();
        if (u == null || u.getKycLevel() == null) {
            return b;
        }
        int n = u.getKycLevel().ordinal();
        if (u.isPhoneVerifie() || n >= KycLevel.NIVEAU_1_TELEPHONE_VERIFIE.ordinal()) {
            b.add(TELEPHONE_VERIFIE);
        }
        if (n >= KycLevel.NIVEAU_3_PIECE_IDENTITE.ordinal()) {
            b.add(IDENTITE_VERIFIEE);
        }
        if (n >= KycLevel.NIVEAU_5_DOCUMENTS_PROFESSIONNELS.ordinal()) {
            b.add(PROFESSIONNEL_VERIFIE);
        }
        return b;
    }

    public static boolean identiteVerifiee(User u) {
        return u != null && u.getKycLevel() != null
                && u.getKycLevel().ordinal() >= KycLevel.NIVEAU_3_PIECE_IDENTITE.ordinal();
    }

    public static String nom(User u) {
        return AdminVues.nom(u);
    }

    /** "Moussa I." : ce que voit un prestataire du client sur la carte d'un projet (RG-13). */
    public static String prenomInitiale(User u) {
        if (u == null) {
            return null;
        }
        Object c = Hibernate.unproxy(u);
        String prenom = null, nom = null;
        if (c instanceof ClientParticulier cp) {
            prenom = cp.getPrenom();
            nom = cp.getNom();
        } else if (c instanceof Artisan a) {
            prenom = a.getPrenom();
            nom = a.getNom();
        } else if (c instanceof IngenieurArchitecte i) {
            prenom = i.getPrenom();
            nom = i.getNom();
        } else {
            return AdminVues.nom(u);
        }
        if (prenom == null || prenom.isBlank()) {
            return nom == null || nom.isBlank() ? "Client" : nom;
        }
        return prenom.trim() + (nom == null || nom.isBlank() ? "" : " " + nom.trim().substring(0, 1).toUpperCase(Locale.ROOT) + ".");
    }

    /** "Nouveau sur Gida Jari" sans avis, sinon "4,6 · 12 avis" (RG-48). */
    public static String libelleNote(Double moyenne, long nombreAvis) {
        if (nombreAvis == 0 || moyenne == null) {
            return "Nouveau sur Gida Jari";
        }
        return String.format(Locale.FRANCE, "%.1f", moyenne) + " · " + nombreAvis + " avis";
    }

    /** Resume d'une personne dans un devis, un chantier, une conversation. */
    public record Personne(String id, String nom, String profileType, List<String> badges) {
        public static Personne de(User u) {
            if (u == null) {
                return null;
            }
            return new Personne(u.getId(), Fiches.nom(u), u.getProfileType() != null ? u.getProfileType().name() : null, Fiches.badges(u));
        }
    }

    /** Carte d'un professionnel dans "Trouver un prestataire" (RG-44, RG-45). */
    public record CartePrestataire(String id, String type, String nom, String metier, String zone,
                                   Boolean disponible, List<String> badges, Double noteMoyenne, long nombreAvis,
                                   String libelleNote, String photoUrl, boolean peutRecevoirDemande,
                                   String raisonIndisponible) {
    }

    public static CartePrestataire carte(User u, long nombreAvis) {
        Object c = Hibernate.unproxy(u);
        String metier = null, zone = null, photo = null;
        Boolean disponible = null;
        if (c instanceof Artisan a) {
            metier = a.getCorpsDeMetier();
            zone = a.getZoneIntervention();
            disponible = a.getDisponibilite() == DisponibiliteStatus.AVAILABLE_NOW;
        } else if (c instanceof EntrepriseBTP e) {
            metier = e.getDomaineActivite();
        } else if (c instanceof IngenieurArchitecte i) {
            metier = i.getSpecialite();
        } else if (c instanceof ONGInstitution o) {
            photo = o.getLogoUrl();
        }
        if (photo == null) {
            photo = u.getPhotoUrl();
        }
        Double moyenne = nombreAvis > 0 ? u.getProfileScore() : null;
        boolean peut = u.isActif() && !Boolean.FALSE.equals(disponible);
        return new CartePrestataire(u.getId(), u.getProfileType() != null ? u.getProfileType().name() : null,
                nom(u), metier, zone, disponible, badges(u), moyenne, nombreAvis, libelleNote(moyenne, nombreAvis),
                photo, peut, peut ? null : "Ce professionnel n'est pas disponible en ce moment.");
    }
}
