-- Gida Jari - V11 : plan de mise a niveau 0.9, lot D
-- AC-03 : blocage de 15 minutes apres 3 codes faux ; VC-02 : document retire par son auteur.
ALTER TABLE otp_verification ADD COLUMN bloque_jusqu_au TIMESTAMPTZ;
CREATE INDEX IF NOT EXISTS idx_otp_phone_created ON otp_verification(phone, created_at);
