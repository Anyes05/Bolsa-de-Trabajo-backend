# SSDLC — Bolsa de Trabajo CCISJ

Planificación, análisis y diseño de seguridad (básico). Las herramientas SAST/SCA/DAST **no van al CI**: se corren en local (`scripts/seguridad` en la carpeta del proyecto).

## 1. Activos

| Activo | Dónde | Impacto si se filtra o altera |
| --- | --- | --- |
| Credenciales y JWT | `usuarios`, sessionStorage | Suplantación de admin, socio o postulante |
| Cédulas, BPS, RUT | postulantes / socios | Datos personales (Ley 18.331) |
| CV y fotos | S3 + base | Currículums de terceros |
| Caja (saldos, cobros) | cuotas, pagos, reintegros | Fraude contable |
| Claves AWS / JWT secret | runtime.env, GitHub Secrets | Acceso a infra y tokens |

## 2. Amenazas y riesgos

| Amenaza | Riesgo | Control |
| --- | --- | --- |
| Fuerza bruta de login | Alto | Límite de intentos (5 / 15 min) + BCrypt |
| Enumeración de correo/cédula | Medio | `/auth/register/availability` responde siempre genérico |
| Socio que ingresa con algo que no es su BPS (cédula u otro número) | Medio | Alta e ingreso del socio solo por BPS (07/12/2026): lista blanca en el DTO, nueva validación en el servicio, login de SOCIO que busca solo por BPS y responde el mismo 401 que una clave incorrecta, y `socio_requiere_bps_check` en la base (V44) |
| Cuentas de demostración con clave publicada en el repo (V4) | Alto | **Pendiente:** ver `scripts/seguridad/HALLAZGOS.md` (revisión manual del 07/12/2026) |
| Clave provisional adivinable | Alto | Clave aleatoria de 14 caracteres (no usa razón social) |
| JWT vivo tras logout | Alto | `token_version` + logout en servidor; JWT 2 h |
| Socio ve todos los CV de un perfil | Alto | Solo el CV de la postulación a su oferta |
| Upload con Content-Type falso | Alto | Firma real (PDF/DOCX, JPG/PNG/WEBP); PDF parseado con tope de páginas/archivo temp |
| Escalada de rol | Alto | `SecurityConfig`: `/admin/**`, `/socio/**`, `/postulante/**`, `/ofertas` admin/socio |
| Clickjacking / MIME sniffing | Medio | Cabeceras Nginx + filtro API |
| Dependencias viejas | Medio | SCA local (Trivy). Spring Boot actualizado a 3.5.16 (24/11/2026); Flyway 11.10.5 fijo |
| Cuota de un mes en que el socio no era socio activo (antes del alta, o de baja antes de un reingreso) | Medio | Las cuotas no se pueden anular (V40/V41), así que el control va antes de emitir. Desde el 07/12/2026 la facturación cobra un mes solo a quien tiene la fecha de alta y el último reingreso a más tardar el último día de ese mes, y el endpoint del admin no factura el mes en curso ni uno futuro (400). La regla está en el backend y la usan la tarea diaria y el endpoint. Pruebas: `TarifaServiceTest`, `SocioSubscriptionDatabaseTest`, CN-API-36 y CN-API-37 |
| SQL injection | Bajo | Consultas parametrizadas (ya estaba) |
| XSS | Bajo | Vue escapa HTML; no hay `v-html` |

## 3. Desarrollo (controles)

- Autenticación: BCrypt, política de clave, provisional 24 h, Google con token distinto al de sesión.
- Autorización declarada por rol. Usuario inactivo no entra. Importado masivo sin `acceso_habilitado` no entra.
- Validación de entradas (Bean Validation + firmas de archivo).
- Identificación del socio solo por BPS: se valida en el DTO (lista blanca) y otra vez en el servicio, y la base lo exige con una restricción (V44). La tabla `usuarios` ya no guarda cédula de ingreso: la columna queda vacía y bloqueada hasta borrarla en la versión siguiente. Los socios que se habían dado de alta con cédula pasan a BPS provisional con el ingreso bloqueado, hasta que el admin cargue el BPS real y habilite el acceso (se les manda una clave provisional nueva). Lo que la migración no puede resolver sola la detiene y la revierte, en lugar de borrar datos sin aviso.
- Integridad de la caja: qué meses se le cobran a cada socio lo decide el backend (`TarifaService`), no la pantalla. No se emiten cuotas de meses anteriores al alta ni de meses de baja anteriores a un reingreso (CS9), ni de meses que todavía no terminaron (CS32a: se cobra a mes vencido). La consulta para revisar lo ya emitido en producción está en `testing.md` (07/12/2026).
- Catálogo de rubros: el backend rechaza un nombre repetido aunque cambien mayúsculas, tildes o espacios, también contra rubros desactivados (CS17).
- Cifrado en tránsito (HTTPS en prod) y secretos fuera del repo (`.gitignore`).
- Logout invalida el JWT en servidor. Cambio de clave también.

## 4. Testing y despliegue (sin CI nuevo)

Correr en la máquina, **no** en GitHub Actions. Desde `Proyecto Final`:

```powershell
.\scripts\seguridad\sast.ps1
.\scripts\seguridad\sca.ps1
.\scripts\seguridad\dast.ps1
```

Anotar hallazgos en `scripts/seguridad/HALLAZGOS.md`.

**Hardening prod (pendiente de deploy):** cabeceras en `nginx.conf` del frontend. Rol IAM en la EC2: no se tocó el job de CI.

**Migraciones y disponibilidad:** el job `migrate` aplica Flyway a RDS antes de que el job `deploy` cambie el contenedor, y el deploy no vuelve solo a la imagen anterior si falla. Por eso una migración no debe borrar ni renombrar algo que la versión en producción todavía usa: primero se deja de usar (expandir) y se borra en una versión posterior (contraer). V44 sigue esta regla con `usuarios.cedula`.

**SSH del pipeline:** `migrate` y `deploy` abren el puerto 22 solo para la IP del runner y quitan esa regla al final, aunque el job falle. Desde el 07/12/2026 el backend espera a la EC2 igual que el frontend: hasta 6 intentos de `ssh-keyscan` y un error que dice qué revisar. Antes, un solo intento fallido cortaba el pipeline sin ningún mensaje. Abrir SSH a mano revocando las demás reglas del grupo corta un deploy en curso: conviene solo agregar la regla propia.

**SCA producto:** Spring Boot se actualizó de 3.3.3 (sin parches públicos OSS) a 3.5.16 el 24/11/2026. Flyway sigue fijo en 11.10.5 por la propiedad `flyway.version`. Se verificó contra PostgreSQL 17 (como RDS): 618 tests, `flyway:migrate` del pipeline sobre base vacía (40 migraciones) y arranque de la app con validación de esquema.

## 5. Términos y condiciones

Ruta pública `/terminos`. El alta de postulante exige checkbox `acceptedTerms`.
