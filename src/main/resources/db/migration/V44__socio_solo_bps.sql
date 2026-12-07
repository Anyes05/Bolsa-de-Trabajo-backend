-- Socios: se registran e ingresan solo con su número de BPS (RF-01 / RNF-01).
-- Se quita la cédula como usuario de ingreso del socio que había agregado V24.
-- Ningún socio se registró con cédula; igualmente, si hubiera alguna cargada o un socio sin BPS,
-- la migración se detiene (y se revierte entera) en lugar de borrar o romper esos datos sin aviso.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM usuarios WHERE NULLIF(btrim(cedula), '') IS NOT NULL) THEN
        RAISE EXCEPTION 'Hay usuarios con cédula de ingreso cargada: pasarlos a BPS antes de aplicar V44';
    END IF;
    IF EXISTS (SELECT 1 FROM usuarios WHERE rol = 'SOCIO' AND NULLIF(btrim(bps), '') IS NULL) THEN
        RAISE EXCEPTION 'Hay socios sin número de BPS: cargarlo antes de aplicar V44';
    END IF;
END $$;

ALTER TABLE usuarios DROP CONSTRAINT IF EXISTS socio_bps_xor_cedula_check;
ALTER TABLE usuarios DROP CONSTRAINT IF EXISTS usuario_identificador_check;

-- Lo único que puede quedar en la columna son textos en blanco, que no son un dato.
UPDATE usuarios SET cedula = NULL WHERE cedula IS NOT NULL;

-- Expandir y contraer: la columna queda vacía y bloqueada, pero todavía no se borra.
-- El pipeline migra la base (job migrate) antes de cambiar el contenedor (job deploy), y hasta
-- ese momento sigue corriendo la versión anterior del backend, que lee esta columna. Borrarla
-- ahora haría fallar todos los ingresos en ese intervalo, y si el deploy fallara no se podría
-- volver a la imagen anterior. Se borra en la versión siguiente, cuando ningún backend la use.
ALTER TABLE usuarios
    ADD CONSTRAINT usuario_sin_cedula_check
    CHECK (cedula IS NULL);

ALTER TABLE usuarios
    ADD CONSTRAINT usuario_identificador_check
    CHECK (email IS NOT NULL OR bps IS NOT NULL);

-- Defensa en profundidad: aunque la API ya lo valida, la base no acepta un socio sin BPS.
ALTER TABLE usuarios
    ADD CONSTRAINT socio_requiere_bps_check
    CHECK (rol <> 'SOCIO' OR (bps IS NOT NULL AND btrim(bps) <> ''));
