DO $$
DECLARE
    duplicate_row RECORD;
    suffix_number INTEGER;
    suffix TEXT;
    candidate_code TEXT;
BEGIN
    FOR duplicate_row IN
        SELECT id,
               clinic_id,
               btrim(internal_code) AS original_code,
               row_number() OVER (
                   PARTITION BY clinic_id, lower(btrim(internal_code))
                   ORDER BY created_at, id
               ) AS duplicate_position
        FROM inventory.materials
        WHERE internal_code IS NOT NULL
          AND btrim(internal_code) <> ''
        ORDER BY clinic_id, lower(btrim(internal_code)), created_at, id
    LOOP
        IF duplicate_row.duplicate_position > 1 THEN
            suffix_number := duplicate_row.duplicate_position;
            LOOP
                suffix := '-dup-' || suffix_number::TEXT;
                candidate_code := left(
                    duplicate_row.original_code,
                    greatest(0, 255 - char_length(suffix))
                ) || suffix;

                EXIT WHEN NOT EXISTS (
                    SELECT 1
                    FROM inventory.materials existing
                    WHERE existing.clinic_id = duplicate_row.clinic_id
                      AND existing.id <> duplicate_row.id
                      AND lower(btrim(existing.internal_code)) = lower(candidate_code)
                );

                suffix_number := suffix_number + 1;
            END LOOP;

            UPDATE inventory.materials
            SET internal_code = candidate_code
            WHERE id = duplicate_row.id;
        END IF;
    END LOOP;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_materials_clinic_internal_code_normalized
    ON inventory.materials (clinic_id, lower(btrim(internal_code)))
    WHERE internal_code IS NOT NULL
      AND btrim(internal_code) <> '';
