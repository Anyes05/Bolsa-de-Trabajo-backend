-- La relación entre la postulación y el perfil laboral se agregó en V19 como opcional,
-- para conservar las postulaciones creadas antes de que existieran los perfiles.
-- La base actual se creó vacía al migrar al laboratorio nuevo y toda postulación se registra
-- con un perfil, así que la columna pasa a ser obligatoria, como en el modelo de dominio.
ALTER TABLE postulaciones ALTER COLUMN perfil_laboral_id SET NOT NULL;
