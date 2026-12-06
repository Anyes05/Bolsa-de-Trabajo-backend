-- Mes vencido: un reintegro cargado durante el mes no se emite en el momento.
-- Queda pendiente en reintegros_programados y se emite con la facturación del
-- mes siguiente (junto a la cuota del período), igual que los recurrentes.
--   tipo  = tipo que tendrá el reintegro emitido (PUNTUAL | RECURRENTE).
--   unico = TRUE si se emite una sola vez y luego se elimina de la programación.
ALTER TABLE reintegros_programados
    ADD COLUMN tipo VARCHAR(20) NOT NULL DEFAULT 'RECURRENTE',
    ADD COLUMN unico BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE reintegros_programados
    ADD CONSTRAINT reintegros_programados_tipo_check CHECK (tipo IN ('PUNTUAL', 'RECURRENTE'));
