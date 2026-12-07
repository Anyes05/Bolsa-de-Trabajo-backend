-- Socios: se registran e ingresan solo con su número de BPS (RF-01 / RNF-01).
-- Se quita la cédula como usuario de ingreso del socio que había agregado V24.
--
-- Los socios dados de alta con cédula pasan a tener un BPS provisional, igual que los de la carga
-- masiva: el campo queda marcado como dato provisional y el ingreso queda bloqueado hasta que el
-- administrador cargue el BPS real en Gestión de socios y use "Habilitar acceso" (eso le manda al
-- socio una clave provisional nueva, con el BPS como usuario). Sin BPS ya no podrían ingresar.
--
-- Lo que no se puede resolver solo detiene la migración, que se revierte entera, en lugar de
-- borrar o romper datos sin aviso.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM usuarios WHERE rol <> 'SOCIO' AND NULLIF(btrim(cedula), '') IS NOT NULL) THEN
        RAISE EXCEPTION 'Hay usuarios que no son socios con cédula de ingreso cargada: revisarlos antes de aplicar V44';
    END IF;
    IF EXISTS (SELECT 1 FROM usuarios u
               WHERE u.rol = 'SOCIO' AND NULLIF(btrim(u.cedula), '') IS NOT NULL
                 AND NOT EXISTS (SELECT 1 FROM socios s WHERE s.usuario_id = u.id)) THEN
        RAISE EXCEPTION 'Hay usuarios socio con cédula de ingreso y sin ficha de socio: revisarlos antes de aplicar V44';
    END IF;
    IF EXISTS (SELECT 1 FROM usuarios
               WHERE rol = 'SOCIO' AND NULLIF(btrim(bps), '') IS NULL AND NULLIF(btrim(cedula), '') IS NULL) THEN
        RAISE EXCEPTION 'Hay socios sin número de BPS: cargarlo antes de aplicar V44';
    END IF;
END $$;

ALTER TABLE usuarios DROP CONSTRAINT IF EXISTS socio_bps_xor_cedula_check;
ALTER TABLE usuarios DROP CONSTRAINT IF EXISTS usuario_identificador_check;

-- Primero la ficha (se ubica por la cédula, que todavía está cargada) y después el usuario.
UPDATE socios s
SET campos_ficticios = CASE
        WHEN NULLIF(btrim(s.campos_ficticios), '') IS NULL THEN 'bps'
        WHEN 'bps' = ANY (string_to_array(replace(s.campos_ficticios, ' ', ''), ',')) THEN s.campos_ficticios
        ELSE s.campos_ficticios || ',bps'
    END,
    acceso_habilitado = FALSE
FROM usuarios u
WHERE s.usuario_id = u.id
  AND u.rol = 'SOCIO'
  AND NULLIF(btrim(u.cedula), '') IS NOT NULL;

-- BPS provisional único: 97 + id del usuario (la carga masiva usa 99 y 98). Si chocara con un BPS
-- existente, la restricción de unicidad hace fallar y revertir toda la migración.
UPDATE usuarios
SET bps = '97' || lpad(id::text, 10, '0'),
    cedula = NULL
WHERE rol = 'SOCIO'
  AND NULLIF(btrim(cedula), '') IS NOT NULL;

-- Lo que queda en la columna son textos en blanco, que no son un dato.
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
