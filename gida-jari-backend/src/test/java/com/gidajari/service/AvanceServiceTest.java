package com.gidajari.service;

import com.gidajari.entity.Artisan;
import com.gidajari.entity.EscrowTransaction;
import com.gidajari.entity.enums.EscrowStatus;
import com.gidajari.entity.enums.KycLevel;
import com.gidajari.entity.enums.ProfileType;
import com.gidajari.repository.EscrowTransactionRepository;
import com.gidajari.repository.NotationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Avance de demarrage : plafonds R-07, remboursement R-10 (exemple chiffre du plan, partie 3). */
class AvanceServiceTest {

    private final EscrowTransactionRepository escrowRepo = mock(EscrowTransactionRepository.class);
    private final NotationRepository notationRepo = mock(NotationRepository.class);
    private final AvanceService service = new AvanceService(escrowRepo, notationRepo, 20, 25, 30, 2, 4.0);

    private Artisan artisan(KycLevel niveau) {
        Artisan a = new Artisan();
        a.setId("a");
        a.setProfileType(ProfileType.ARTISAN);
        a.setKycLevel(niveau);
        return a;
    }

    @Test
    void remboursementExempleDuPlan() {
        List<Long> parts = AvanceService.remboursements(List.of(2_500_000L, 3_000_000L, 2_500_000L, 2_000_000L), 2_000_000L);
        assertThat(parts).containsExactly(500_000L, 600_000L, 500_000L, 400_000L);
    }

    @Test
    void laDerniereEtapePrendLeResteEtLAvanceFinitAZero() {
        List<Long> parts = AvanceService.remboursements(List.of(333_333L, 333_333L, 333_334L), 250_001L);
        assertThat(parts.stream().mapToLong(Long::longValue).sum()).isEqualTo(250_001L);
        assertThat(AvanceService.remboursements(List.of(1_000L, 2_000L), 0L)).containsExactly(0L, 0L);
    }

    @Test
    void plafondsSelonLeNiveau() {
        assertThat(service.plafond(artisan(KycLevel.NIVEAU_2_IDENTITE_DECLAREE)).plafondPct()).isZero();
        assertThat(service.plafond(artisan(KycLevel.NIVEAU_3_PIECE_IDENTITE)).plafondPct()).isEqualTo(20);
        assertThat(service.plafond(artisan(KycLevel.NIVEAU_5_DOCUMENTS_PROFESSIONNELS)).plafondPct()).isEqualTo(25);

        Artisan confirme = artisan(KycLevel.NIVEAU_3_PIECE_IDENTITE);
        confirme.setProfileScore(4.5);
        EscrowTransaction fini = new EscrowTransaction();
        fini.setStatut(EscrowStatus.COMPLETED);
        when(escrowRepo.findByBeneficiaireIdOrderByCreatedAtDesc("a")).thenReturn(List.of(fini, fini));
        when(notationRepo.countByNotePourIdAndMasqueFalse("a")).thenReturn(3L);
        assertThat(service.plafond(confirme).plafondPct()).isEqualTo(30);
    }

    @Test
    void avanceBloqueeAuDelaDuPlafond() {
        Artisan a = artisan(KycLevel.NIVEAU_3_PIECE_IDENTITE);
        assertThat(service.verifier(a, 1_500_000, 500_000, 10_000_000)).isEqualTo(20);
        assertThatThrownBy(() -> service.verifier(a, 1_500_000, 500_001, 10_000_000))
                .hasMessageContaining("20 %");
        assertThatThrownBy(() -> service.verifier(artisan(KycLevel.NIVEAU_2_IDENTITE_DECLAREE), 1, 0, 10_000_000))
                .hasMessageContaining("pièce d'identité");
    }
}
