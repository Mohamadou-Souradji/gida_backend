package com.gidajari.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Vues des documents d'un chantier : contrat, avenants, proces-verbaux, conditions generales. */
public final class Documents {

    private Documents() {
    }

    /** Conditions generales en vigueur (DC-07). */
    public record ConditionsVue(String version, String titre, String contenu, String resume, Instant enVigueurLe) {}

    /** Resume d'un contrat dans l'ecran du chantier. */
    public record ContratResume(String id, String numero, String type, String titre, String statut,
                                Instant accepteClientLe, Instant acceptePrestataireLe, Instant signeLe,
                                boolean jAiAccepte, boolean jePeuxAccepter, String cgVersion, Instant createdAt) {}

    /** Contrat complet : contenu fige a la generation, empreinte, avenants (DC-01). */
    public record ContratVue(ContratResume contrat, Map<String, Object> contenu, String empreinte,
                             List<AvenantVue> avenants, String monRole) {}

    public record AvenantVue(String id, int numero, String type, String statut, String motif,
                             Fiches.Personne proposePar, boolean jeLaiPropose, boolean jePeuxDecider,
                             String etapeId, Integer etapeNumero, String etapeLibelleAvant,
                             Long montantAvantFcfa, String libelle, Long montantFcfa, Integer dureeJours,
                             String delaiAvant, String nouveauDelai, String motifRefus,
                             Instant createdAt, Instant decideLe) {}

    public record ProcesVerbalVue(String id, String numero, String type, String titre, String decision,
                                  String motif, List<String> reserves, Integer delaiLeveeJours,
                                  Instant reservesLeveesLe, boolean automatique, Integer etapeNumero,
                                  String etapeLibelle, Instant createdAt, Map<String, Object> contenu,
                                  boolean jePeuxLeverReserves) {}

    /** Tous les documents d'un chantier (onglet "Documents"). */
    public record DocumentsChantier(ContratResume contrat, List<AvenantVue> avenants,
                                    List<ProcesVerbalVue> procesVerbaux, boolean receptionPossible,
                                    boolean avenantPossible, String monRole) {}
}
