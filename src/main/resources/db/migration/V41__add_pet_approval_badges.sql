-- Independent vet and rescue approvals for public pet badges.
-- Listing a rehoming post no longer depends on these flags.

ALTER TABLE pets ADD COLUMN vet_approved BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE pets ADD COLUMN rescue_approved BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE pets ADD COLUMN vet_approved_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE pets ADD COLUMN rescue_approved_at TIMESTAMP WITH TIME ZONE;

-- Existing sign-offs count as vet approval.
UPDATE pets
SET vet_approved = TRUE,
    vet_approved_at = COALESCE(vet_approved_at, CURRENT_TIMESTAMP)
WHERE id IN (SELECT pet_id FROM vet_signoffs);

-- Pets that already reached the public adoption statuses keep the vet badge
-- even if a sign-off row is missing.
UPDATE pets
SET vet_approved = TRUE,
    vet_approved_at = COALESCE(vet_approved_at, CURRENT_TIMESTAMP)
WHERE vet_approved = FALSE
  AND status IN ('AVAILABLE', 'IN_PROGRESS', 'ON_HOLD', 'ADOPTED');

-- Rescue acceptance, or a rescue-owned listing, counts as rescue approval.
UPDATE pets
SET rescue_approved = TRUE,
    rescue_approved_at = COALESCE(rescue_approved_at, CURRENT_TIMESTAMP)
WHERE rescue_org_id IS NOT NULL
  AND status IN ('PENDING_VET', 'AVAILABLE', 'IN_PROGRESS', 'ON_HOLD', 'ADOPTED');

CREATE INDEX idx_pets_vet_approved ON pets(vet_approved);
CREATE INDEX idx_pets_rescue_approved ON pets(rescue_approved);
