# Plan de testing del proyecto final — CCISJ

Fecha de referencia: 11/11/2026.

## Cobertura JaCoCo

JaCoCo se integra al ciclo Maven: instrumenta las pruebas JUnit con `prepare-agent`
y genera HTML, XML y CSV durante `verify`. No se excluyen servicios, controladores
ni entidades para aumentar artificialmente el porcentaje.

- Ejecutar unitarias: `mvn --batch-mode clean verify`.
- Incluir pruebas de PostgreSQL: `mvn --batch-mode clean verify "-DtestJdbcUrl=jdbc:postgresql://127.0.0.1:5432/ccisj_test" "-DtestJdbcUser=ccisj_test" "-DtestJdbcPassword=ccisj_test"`, exclusivamente con una base de laboratorio aislada.
- Abrir [reporte visual](target/site/jacoco/index.html) luego de una ejecución exitosa.
  Permite navegar paquetes, clases y líneas con cobertura de instrucciones y ramas.
- CI conserva `backend-jacoco-coverage` junto al artifact de Surefire; descargar y
  extraer el directorio completo antes de abrir `index.html`.

Las pruebas de BD omitidas no aportan ejecución al reporte local. La prueba de
reset destructivo sigue opt-in y no se habilita para perseguir cobertura.
La cobertura mide código ejecutado, no demuestra por sí sola cumplimiento de RF,
seguridad ni calidad de las aserciones. Backend y frontend se miden por separado.
No se impone un umbral de 100% sin medir primero la base real y cubrir reglas
de negocio. La configuración incorporada no equivale a una ejecución aprobada:
se deben conservar los porcentajes y resultados del reporte generado.

Validación local intentada el 21/11/2026: `mvn --batch-mode clean verify`
reconoció el plugin, pero falló resolviendo sus dependencias desde Maven Central
con `Permission denied: getsockopt` bajo el sandbox. No se ejecutaron las pruebas
ni se generó un reporte en esa ejecución local.

Validación en [CI del PR de JaCoCo](https://github.com/Anyes05/Bolsa-de-Trabajo-backend/actions/runs/44939879477)
el 21/11/2026, commit `7575e79`: **BUILD SUCCESS**, 111 casos reportados,
110 ejecutados sin fallos ni errores y 1 omitido (`OperationalResetDatabaseTest`,
reset destructivo deliberadamente opt-in). Migración y despliegue productivos
no se ejecutaron. Los artifacts de Surefire y JaCoCo se generaron y descargaron.

Base medida sobre las 202 clases analizadas, sin exclusiones manuales:

| Métrica | Cubierto | Total | Porcentaje |
|---|---:|---:|---:|
| Líneas | 1888 | 3900 | 48,41% |
| Ramas | 612 | 1747 | 35,03% |
| Instrucciones | 9863 | 20342 | 48,49% |

Estos porcentajes son la base real, no el objetivo final ni evidencia de 100%.
Priorizar nuevas pruebas de reglas de negocio y sus caminos de error usando
las líneas y ramas no cubiertas del reporte. La ejecución en CI no soluciona
el bloqueo local de npm/Maven del sandbox.

Segunda medición verificada en
[CI tras ampliar límites de autenticación y aniversarios](https://github.com/Anyes05/Bolsa-de-Trabajo-backend/actions/runs/44941735388)
el 21/11/2026: **120 casos reportados**, 119 ejecutados sin fallos ni errores
y el reset destructivo omitido. JaCoCo pasó a **1990 de 3900 líneas (51,03%)**,
**658 de 1747 ramas (37,66%)** y **10351 de 20342 instrucciones (50,88%)**.
El incremento respecto de la base fue de 102 líneas y 46 ramas cubiertas.

Corrección CI posterior al merge (11/11/2026): fixtures de `ProfilePhotoServiceTest` adaptados a detección por firma real, conservando rechazo de contenido falso y límite de 5 MB. Pruebas de notificaciones adaptadas a la API unificada por rol. Validación dirigida: 12 JUnit aprobadas, ninguna omitida; no se deshabilitó validación productiva.

### Medición local ampliada (21/11/2026)

`mvn clean verify` con PostgreSQL 16 descartable en Docker y
`testJdbcUrl=jdbc:postgresql://127.0.0.1:55440/ccisj_test` aprobado:
**163 casos reportados**, **162 ejecutados**, sin fallos ni errores.
Solo se omite el reset destructivo, que conserva su activación separada.
El contenedor de laboratorio se elimina al finalizar; no se utiliza producción.

JaCoCo sobre las mismas 202 clases: **2337 de 3900 líneas (59,92%)**,
**815 de 1747 ramas (46,65%)** y
**12215 de 20342 instrucciones (60,05%)**.
Las pruebas nuevas de [postulaciones](src/test/java/uy/ccisj/api/oferta/PostulacionServiceTest.java)
cubren oferta cerrada/vencida, duplicados, perfil propio visible, CV asociado,
historial sin perfil/CV y ausencia de postulante/oferta.
`PostulacionService` alcanza **100% de líneas y ramas**; esto no representa
100% del backend. Parte del comportamiento ya estaba ejecutado por las
pruebas PostgreSQL, por lo que el incremento global de líneas es pequeño.

### Evidencia RF-05 (11/11/2026)

- PostgreSQL 16 aislado en Docker, sin acceso a producción: **35 tests JUnit aprobados**, 0 fallos/errores/omitidos entre `HistorialContableDatabaseTest` (7), `CajaInactivePaymentsDatabaseTest` (7), `SocioSubscriptionDatabaseTest` (6), `SaldoCuentaTest` (4), `MorosidadRulesTest` (4) y `PadronExcelParserTest` (7).
- Reproducir con el helper existente `DatabaseTestConfig`: `mvn "-Dtest=HistorialContableDatabaseTest,CajaInactivePaymentsDatabaseTest,SocioSubscriptionDatabaseTest,SaldoCuentaTest,MorosidadRulesTest,PadronExcelParserTest" "-DtestJdbcUrl=jdbc:postgresql://localhost:55439/ccisj_test" test`. Usuario/contraseña de laboratorio por defecto `ccisj_test`; requiere instancia **aislada** con permisos de migración y creación de roles para probar el rol restringido. No ejecutar contra datos reales.
- Cobertura: backfill desde V37 de cuotas, pagos y reintegros existentes; el journal solo admite emisiones y las cuotas solo PENDIENTE/PAGADO; bloqueo SQL de edición/borrado/truncado; rol no propietario sin INSERT directo al journal ni capacidad para desactivar triggers; rollback de cobro; estados PAGADO y timbre recurrente; baja de programación conserva cargo; job de facturación y reintentos sin duplicados; no filtración de contexto entre transacciones.
- API: el historial contable es un registro interno de la base; ningún endpoint lo expone, lo altera ni lo borra. Tampoco hay endpoints para alterar o borrar cuotas, pagos o reintegros emitidos.
- Fuentes investigadas: `CajaService`, `TarifaService`, `FacturacionMensualScheduler`, entidades/repositorios contables, historial de suscripciones e importador. Las tarifas ya emitidas no se editan; programas recurrentes se cambian/borran sin borrar cargos; el importador crea socios/suscripciones, no movimientos monetarios. Los triggers centralizan la emisión para evitar doble registro por distintos caminos.
- Despliegue: usar propietario de migraciones separado del rol runtime. Conceder al runtime SELECT del journal, **no** INSERT/UPDATE/DELETE/TRUNCATE ni propiedad de tablas/esquemas; el trigger SECURITY DEFINER con search path fijado realiza los INSERT. No conceder CREATE sobre el esquema confiable. No se alteró ningún rol productivo. El propietario/superusuario puede desactivar triggers o cambiar funciones: esta implementación no es almacenamiento WORM externo ni protege contra un administrador de BD hostil. El contexto `app.contable_*` identifica ADMIN/email y JOB; quien tenga credenciales SQL puede suplantarlo, por lo que su custodia sigue siendo necesaria.
- El backfill marca `MIGRACION`: conserva fecha de negocio dentro del snapshot, pero no inventa autor ni fecha técnica original. Registra la fecha de migración como fecha de registro. La tabla no usa FK a socio para no perder la evidencia por cambios externos; los movimientos operativos existentes mantienen sus FK.

## 1. Objetivo y ubicación del plan

Completar la etapa de testing del Sistema de Gestión Integrado del Centro Comercial e Industrial de San José mediante una pirámide de pruebas, priorizando reglas de negocio y flujos de demostración.

Este es el **plan principal**, ubicado en backend porque concentra las reglas, las migraciones, la persistencia, los jobs y el envío de correos. El frontend mantiene su [checklist específico](https://github.com/Anyes05/Bolsa-de-Trabajo-frontend/blob/master/testing.md), sin duplicar este plan.

Tener ambos documentos dentro de sus repositorios permite versionarlos y consultarlos independientemente. No se recomienda guardar el único plan en la carpeta superior del proyecto, que no pertenece a ninguno de los dos repositorios.

**Este documento distingue automatización incorporada de trabajo pendiente: no certifica que todo esté probado.** Las casillas se marcan solamente al adjuntar evidencia reproducible.

## 2. Punto de partida

El avance comunicado inicialmente por el equipo indicaba los RF como implementados. Al contrastar el listado detallado con ambos repositorios se encontraron requisitos parciales y diferencias de alcance: **no corresponde afirmar cumplimiento total del documento original**. Se reportaron verificaciones funcionales de:

- Autenticación y roles; login, registro y vínculo con Google para postulantes.
- Comunicados por campana y correo, con pop-ups bloqueantes.
- Aniversarios automáticos con job diario, notificación y correo.
- Retención tras dos meses de inactividad: aviso, gracia, ocultamiento y confirmación de permanencia.
- Plantillas HTML de correos con identidad CCISJ para credenciales, comunicados, aniversario, permanencia y selección.

Las verificaciones E2E reportadas en producción son antecedentes; **no equivalen a una suite Playwright automatizada y repetible**.

Base técnica observada:

| Área | Situación |
|---|---|
| Backend | Existen pruebas JUnit de autenticación, Google, saldo, morosidad, plantillas, notificaciones, fotos e importación. |
| Persistencia | Existen pruebas con PostgreSQL aislado para fotos, disponibilidad, CV único, suscripciones, cobros de inactivos y reserva del nombre de empresa. Requieren activación explícita. |
| Frontend | Existen Vitest para filtros de Caja y campos ficticios, además de pruebas Node en `tests/`. |
| CI backend | El job `test` ejecuta `mvn --batch-mode clean verify`. |
| CI frontend | Workflow reutilizable con Vitest, Node, tipos/build y smoke público Playwright; publicación de imagen condicionada a tests. Ejecución remota pendiente. |
| Playwright y GreenMail | GreenMail incorporado a las pruebas JUnit del backend. Playwright incorporado para UI pública escritorio/móvil; siguen pendientes los ocho E2E de stack real. |

No usar una ejecución exitosa con pruebas de base de datos omitidas como evidencia de integración completa.

### 2.1. Relevamiento de RF y RNF contra el código

Referencia de revisión: backend `fbfbff5`, frontend `49cb966`, más este documento. Se revisaron fuentes, pantallas, servicios, migraciones, dependencias, configuración y workflows de ambos repositorios; no se inspeccionó AWS en vivo en este relevamiento.

Estados:

- **Implementado:** existe un recorrido identificable; no significa prueba aprobada.
- **Parcial / divergente:** hay una base utilizable, pero no cumple literalmente todo el requisito.
- **No encontrado:** no se halló implementación en los repositorios revisados; no se da por existente.
- **Por verificar:** requiere medición, evidencia del despliegue o validación externa.

#### Requerimientos funcionales

| RF | Estado observado | Qué probar ahora / diferencia pendiente | Evidencia principal |
|---|---|---|---|
| RF-01 | Implementado | CRUD con baja lógica, campos del socio, fechas y directivo. El socio se registra **solo con su número de BPS** (9 dígitos o más), que también es su usuario de ingreso. Desde V44 (07/12/2026) no hay alta ni ingreso de socios con cédula: la cédula de una persona física va en el campo RUT/Cédula, que es solo un dato fiscal. Los socios que se habían dado de alta con cédula pasan a BPS provisional hasta que el admin cargue el real. Probar BPS válido y con puntos o guiones; menos de 9 dígitos, una cédula enviada como BPS, letras o símbolos (400); BPS repetido (409). | [SocioService](src/main/java/uy/ccisj/api/socio/SocioService.java), [SocioCreateDTO](src/main/java/uy/ccisj/api/socio/dto/SocioCreateDTO.java), [V44](src/main/resources/db/migration/V44__socio_solo_bps.sql), [SocioCreateDTOValidationTest](src/test/java/uy/ccisj/api/socio/dto/SocioCreateDTOValidationTest.java). |
| RF-02 | Parcial | Existen monto, medio, cobros y reintegros puntuales/recurrentes. La fecha del cobro se asigna con `LocalDate.now()`; no existe elección manual de fecha en el DTO. No planificar un selector de fecha de pago como función disponible. | [CajaService](src/main/java/uy/ccisj/api/socio/CajaService.java), [RegistrarCobroDTO](src/main/java/uy/ccisj/api/socio/dto/RegistrarCobroDTO.java). |
| RF-03 | Parcial / semántica divergente | Hay filtros y colores. “Con deuda” usa saldo positivo; “Al día” usa ausencia de deuda vencida y puede tener cargos aún no vencidos, por lo que no equivale siempre a cuenta saldada. Probar esa diferencia y resolver la redacción del RF. | [CajaService](src/main/java/uy/ccisj/api/socio/CajaService.java), [SaldoCuenta](src/main/java/uy/ccisj/api/socio/SaldoCuenta.java), frontend `src/utils/cajaFilters.ts`. |
| RF-04 | Parcial; recargos excluidos por el código | Existe tarifa por año y emisión mensual. **No hay recargos automáticos**: las reglas declaran expresamente “sin recargos por mora: decisión de producto”. Probar cuota/saldo/morosidad sin intereses; registrar la exclusión como decisión por aprobar contra el RF. Desde el 07/12/2026 la emisión de un mes solo incluye a los socios activos al cierre de ese mes: no cobra meses anteriores a la fecha de alta ni meses de baja anteriores a un reingreso. Tampoco se puede facturar el mes en curso ni uno futuro: se cobra a mes vencido (secciones del 07/12/2026 al final). | [TarifaService](src/main/java/uy/ccisj/api/socio/TarifaService.java), [MorosidadRules](src/main/java/uy/ccisj/api/socio/MorosidadRules.java), [SocioSubscriptionHistory](src/main/java/uy/ccisj/api/socio/SocioSubscriptionHistory.java). |
| RF-05 | Historial append-only implementado; correcciones de pagos pendientes de política de conciliación | V40 conserva snapshots de cuotas, pagos y reintegros; triggers bloquean UPDATE/DELETE/TRUNCATE del historial y cambios de importes/borrado de emitidos. Se permiten estados de cobro y configuración de timbre legítimos, sin duplicar asientos. Cada asiento guarda autor, fecha y motivo. No se afirma invulnerabilidad ante propietario/superusuario que deshabilite controles. | [HistorialContableService](src/main/java/uy/ccisj/api/socio/HistorialContableService.java), [V40](src/main/resources/db/migration/V40__immutable_accounting_history.sql), [V41](src/main/resources/db/migration/V41__remove_cuota_annulment.sql), [pruebas PostgreSQL](src/test/java/uy/ccisj/api/socio/HistorialContableDatabaseTest.java). |
| RF-06 | Parcial | Importa `.xls`/`.xlsx`, no CSV. Exporta padrón completo y Caja con selección/estados/fechas propios del modal. El modal reinicia sus filtros al abrir: no hereda automáticamente el filtro activo del listado. Probar lo existente y registrar ambas diferencias. | [SocioImportService](src/main/java/uy/ccisj/api/socio/importacion/SocioImportService.java), frontend `AdminDashboardView.vue`, `sociosExcelService.ts`, `cajaExcelService.ts`. |
| RF-07 | Implementado | Alta, edición y baja/reactivación lógica de rubros; duplicados y permisos ADMIN. Desde el 07/12/2026 un nombre se considera repetido aunque cambien mayúsculas, tildes o espacios, incluso contra un rubro desactivado. | [RubroAdminService](src/main/java/uy/ccisj/api/catalogo/RubroAdminService.java). |
| RF-08 | Implementado | Registro, datos personales y CV manual generado como PDF o archivo cargado; persistencia y recuperación. | [AuthService](src/main/java/uy/ccisj/api/auth/AuthService.java), [CvService](src/main/java/uy/ccisj/api/postulante/CvService.java), frontend `PostulantePerfilesView.vue`. |
| RF-09 | Parcial / modelo distinto al texto | Múltiples perfiles y un CV máximo por perfil, almacenado en S3. Un perfil admite hasta **4 rubros**, no exactamente uno; registro y edición aplican ese límite por perfil. No confundirlo con límite global de perfiles. Probar modelo actual; aclarar “sin límite de rubros” contra esta regla. | [PerfilLaboral](src/main/java/uy/ccisj/api/postulante/PerfilLaboral.java), [PostulantePerfilController](src/main/java/uy/ccisj/api/postulante/PostulantePerfilController.java), [RegisterApplicantRequest](src/main/java/uy/ccisj/api/auth/RegisterApplicantRequest.java), [V34](src/main/resources/db/migration/V34__single_cv_per_profile.sql). |
| RF-10 | Implementado | Alta/edición/pausa/cierre por SOCIO titular y ADMIN; fecha exacta o indefinida y vencimiento. Incluir reserva opcional del nombre de empresa, visible por defecto. | [OfertaEmpleoService](src/main/java/uy/ccisj/api/oferta/OfertaEmpleoService.java). |
| RF-11 | Parcial / política a aclarar | Búsqueda, filtro, consulta de CV y selección de perfil al postular existen. El acceso a Bolsa exige socio activo, **no exige estar al día**: un moroso activo puede acceder. No escribir una prueba que espere bloqueo por mora como si ya existiera. | [SocioBolsaController](src/main/java/uy/ccisj/api/socio/SocioBolsaController.java), [MorosidadRules](src/main/java/uy/ccisj/api/socio/MorosidadRules.java), [PostulacionService](src/main/java/uy/ccisj/api/oferta/PostulacionService.java). |
| RF-12 | Implementado | Vista ADMIN de postulantes, incluidos pausados, y gestión de ofertas desde administración. | [AdminPostulanteController](src/main/java/uy/ccisj/api/postulante/AdminPostulanteController.java), [OfertaEmpleoController](src/main/java/uy/ccisj/api/oferta/OfertaEmpleoController.java). |
| RF-13 | Implementado | Retención por dos meses, aviso, gracia, ocultamiento y confirmación; probar tiempo y persistencia sin esperar meses reales. | [RetencionPermanenciaService](src/main/java/uy/ccisj/api/postulante/RetencionPermanenciaService.java), [scheduler](src/main/java/uy/ccisj/api/postulante/RetencionPermanenciaScheduler.java). |
| RF-14 | Implementado | Comunicados a socios activos o directivos activos por campana + correo. El envío SMTP sucede después de persistir: probar reporte de fallos parciales, no asumir rollback de toda la difusión. Audiencia de postulantes no habilitada en este flujo. | [ComunicadoService](src/main/java/uy/ccisj/api/comunicado/ComunicadoService.java). |
| RF-15 | Implementado | Aniversario por fecha específica, no por alta; campana y envío SMTP best-effort, deduplicación y 29 de febrero. | [AniversarioService](src/main/java/uy/ccisj/api/socio/AniversarioService.java), [scheduler](src/main/java/uy/ccisj/api/socio/AniversarioScheduler.java). |
| RF-16 | Implementado mediante acción explícita | Leer notificaciones y comunicar selección/no selección. El socio usa la acción de notificar/contactar: cambiar solo el estado de una candidatura no equivale a enviar ese correo. Probar empresa real incluso en oferta reservada. | [SocioBolsaController](src/main/java/uy/ccisj/api/socio/SocioBolsaController.java), [NotificacionService](src/main/java/uy/ccisj/api/notificacion/NotificacionService.java). |
| RF-17 | Implementado con cierre adicional | Pop-up bloqueante: no cerrar por Escape/fondo; permite X y botón de confirmación/cierre. No exigir exclusivamente X sin acordar ese ajuste de UX. | Frontend `src/components/socio/SocioShell.vue`, [NotificacionService](src/main/java/uy/ccisj/api/notificacion/NotificacionService.java). |
| RF-18 | Parcial | Fotos para los tres roles. ADMIN: foto/contraseña, correo de acceso solo lectura. SOCIO: datos de empresa, contacto y contraseña. POSTULANTE: datos/foto y formulario de cambio de contraseña local con clave actual, nueva y confirmación; correo deshabilitado. Cuentas creadas solo con Google mantienen ingreso Google; no se agregó recuperación/creación de clave sin clave actual. No hay silenciado de correo ni descripción genérica editable en todos los perfiles. | [ProfilePhotoService](src/main/java/uy/ccisj/api/auth/ProfilePhotoService.java), [AuthService](src/main/java/uy/ccisj/api/auth/AuthService.java), [User](src/main/java/uy/ccisj/api/user/User.java); frontend `AdminPerfilView.vue`, `SocioPerfilView.vue`, `PostulanteMiPerfilView.vue`. |
| RF-19 | Implementado con ampliación | Selección de rol, acceso socio **solo por BPS** (una cédula u otro número da 401, el mismo mensaje que una clave incorrecta), correo/clave para otros roles y Google para postulantes; logout en shells. Correo válido no está restringido globalmente a dominio Gmail/institucional: no presumir esa validación. | [AuthService](src/main/java/uy/ccisj/api/auth/AuthService.java), [GoogleAuthService](src/main/java/uy/ccisj/api/auth/GoogleAuthService.java), frontend `SessionView.vue` y shells. |
| RF-20 | Implementado | Baja desactiva usuario; obligación y plazo de 24 h para cambio de clave provisional; comprobar también token previo a la baja y bloqueo de rutas antes del cambio. | [SocioService](src/main/java/uy/ccisj/api/socio/SocioService.java), [AuthService](src/main/java/uy/ccisj/api/auth/AuthService.java), [JwtAuthenticationFilter](src/main/java/uy/ccisj/api/auth/JwtAuthenticationFilter.java). |
| RF-21 | Implementado con fallo explícito | Alta intenta enviar credenciales; si SMTP falla, el socio puede quedar creado con resultado de envío fallido y opción de reenvío. Probar este contrato; no exigir recepción garantizada por el alta. | [SocioService](src/main/java/uy/ccisj/api/socio/SocioService.java). |
| RF-22 | Implementado | Gestión de Socios busca por razón social, BPS, RUT y otros datos; Caja mantiene su búsqueda fiscal. No confundir ambos buscadores. | Frontend `src/views/admin/AdminSociosView.vue`, `src/utils/cajaFilters.ts`. |
| RF-23 | Implementado | Pausa global persistente; no elimina cuenta, oculta en búsquedas de socios y conserva visibilidad ADMIN. | [PostulanteDisponibilidadController](src/main/java/uy/ccisj/api/postulante/PostulanteDisponibilidadController.java), [SocioBolsaController](src/main/java/uy/ccisj/api/socio/SocioBolsaController.java), [AdminPostulanteController](src/main/java/uy/ccisj/api/postulante/AdminPostulanteController.java). |
| RF-24 | Parcial en “listado completo” | Permiso exclusivo de directivos validado por backend. El directorio filtra usuarios activos: no lista todos los socios de baja. Probar denegación al estándar y listado actual; resolver si “completo” incluye inactivos. Esto no certifica cumplimiento legal integral. | [SocioService.listDirectorio](src/main/java/uy/ccisj/api/socio/SocioService.java), [SocioDirectorioController](src/main/java/uy/ccisj/api/socio/SocioDirectorioController.java). |

Las referencias frontend de esta tabla corresponden al [repositorio frontend](https://github.com/Anyes05/Bolsa-de-Trabajo-frontend/tree/master/src); sus diferencias principales también figuran en su `testing.md`.

#### Requerimientos no funcionales

| RNF | Estado observado | Alcance de testing real / brecha | Evidencia |
|---|---|---|---|
| RNF-01 | Implementado | IDs autogenerados y unicidad de BPS. V44 exige a todo usuario SOCIO un BPS no vacío (`socio_requiere_bps_check`) y deja la columna `usuarios.cedula` vacía y bloqueada (`usuario_sin_cedula_check`); se borra en la versión siguiente (ver 2.2). Un socio dado de alta con cédula pasa a BPS provisional (`97` + id) con el ingreso bloqueado, como los de la carga masiva. Lo que no se puede resolver solo (cédula en alguien que no es socio, socio con cédula sin ficha, socio sin BPS ni cédula, BPS provisional ya ocupado) detiene y revierte la migración, para no perder ni romper datos en silencio. Validar con PostgreSQL real: `SocioSoloBpsMigrationDatabaseTest`. | [V1](src/main/resources/db/migration/V1__initial_auth_schema.sql), [V44](src/main/resources/db/migration/V44__socio_solo_bps.sql), [User](src/main/java/uy/ccisj/api/user/User.java), [SocioSoloBpsMigrationDatabaseTest](src/test/java/uy/ccisj/api/user/SocioSoloBpsMigrationDatabaseTest.java). |
| RNF-02 | Implementado; responsive por verificar visualmente | Vue 3, Java 21/Spring Boot, REST/JPA/Hibernate/Flyway. Revisar build/migraciones y escritorio/móvil. | [pom.xml](pom.xml), [application.yml](src/main/resources/application.yml), frontend `package.json`, `src/assets/css/app.css`. |
| RNF-03 | Parcial | Spring Security, BCrypt, JWT y Google con validación de ID token existen. No se usa un flujo configurado de Spring `oauth2Login`; probar la implementación Google real. No se encontraron SAST/DAST en los workflows ni páginas/registro de aceptación de términos/privacidad. HTTPS forzado y política TLS no quedan demostrados por el repo: Nginx del contenedor escucha HTTP 80; un proxy externo podría terminar TLS. Verificar despliegue con autorización. No certificar la Ley 18.331 solo con pruebas técnicas. | [SecurityConfig](src/main/java/uy/ccisj/api/auth/SecurityConfig.java), [GoogleTokenVerifier](src/main/java/uy/ccisj/api/auth/GoogleTokenVerifier.java), [pom.xml](pom.xml), [workflow backend](.github/workflows/ci-cd.yml); frontend `nginx.conf`, workflows y rutas. |
| RNF-04 | Integración/configuración existente; despliegue por verificar | Docker, GitHub Actions, despliegue EC2/ECR, referencia a RDS y servicio S3 presentes. La salud, permisos y configuración actual de AWS requieren evidencia del entorno. Frontend test y deploy son workflows separados: no hay dependencia explícita del deploy sobre el resultado del workflow test. | [Dockerfile](Dockerfile), [workflow backend](.github/workflows/ci-cd.yml), [S3StorageService](src/main/java/uy/ccisj/api/storage/S3StorageService.java); frontend `Dockerfile`, `.github/workflows/deploy-ecr.yml`, `.github/workflows/test.yml`. |
| RNF-05 | SMTP implementado; Gmail API no | `JavaMailSender` hacia SMTP Gmail con STARTTLS. **SMTP y Gmail API no son lo mismo**; no hay cliente Gmail API de envío. Probar SMTP con GreenMail y recepción Gmail manual; corregir la redacción o tratar Gmail API como desarrollo futuro si es obligatorio. | [MailNotificationService](src/main/java/uy/ccisj/api/mail/MailNotificationService.java), [application.yml](src/main/resources/application.yml), [pom.xml](pom.xml). |
| RNF-06 | Implementado (23/11/2026) | Tipografía única Inter (antes se mezclaban Source Sans 3, Manrope y Newsreader). Modo claro y oscuro con selector sol/luna en la barra superior de los tres roles y flotante en las pantallas públicas; por defecto sigue el tema del sistema y recuerda la elección (`localStorage`). Los colores fijos pasaron a tokens (`src/assets/css/theme.css`): el modo claro conserva exactamente los colores anteriores y el oscuro mantiene los verdes de marca y los degradados. Los verdes de marca no se unificaron a un único valor para no cambiar el diseño aprobado. | Frontend `src/assets/css/theme.css`, `src/composables/useTheme.ts`, `src/components/ThemeToggle.vue`. |
| RNF-07 | No acreditado, requiere medición | No se encontró benchmark automatizado que demuestre **tiempos estrictamente menores a 2 s** para filtrado de Caja, consultas contables y catálogo. No es una función inexistente: los tres flujos existen y sí deben medirse. | [CajaService](src/main/java/uy/ccisj/api/socio/CajaService.java), [SocioBolsaController](src/main/java/uy/ccisj/api/socio/SocioBolsaController.java), tests y frontend `AdminDashboardView.vue`. |

### 2.2. Fuera de las pruebas de aceptación actuales

No crear casos que pretendan usar estas funciones como si estuvieran listas:

- Recargos automáticos por mora.
- Elección manual de fecha del cobro.
- Importación CSV.
- Silenciar notificaciones por correo.
- Edición universal de descripción/correo/contraseña en la UI de perfil de los tres roles.
- Modo oscuro y cambio claro/oscuro.
- Envío mediante Gmail API.
- Bitácora técnica inviolable/append-only garantizada por BD.
- Pantallas de términos/privacidad y aceptación persistida no encontradas.
- Ejecución de SAST/DAST como controles ya conectados a CI.

Estas ausencias **no son aprobaciones ni exclusiones automáticas de los requisitos**. Registrar una brecha por cada una: implementar antes de la aceptación o aprobar por escrito un cambio de alcance con el equipo/tutor/cliente. Una prueba negativa que confirme ausencia o rechazo puede documentar la brecha, pero no constituye prueba de la funcionalidad pendiente.

La infraestructura nueva de pruebas (Playwright, GreenMail, fixtures y reportes) sí pertenece al trabajo de testing propuesto; no debe confundirse con funcionalidades de producto inexistentes.

Decisiones pendientes antes de fijar resultados esperados:

- [ ] Ratificar la exclusión de recargos y documentar el modelo real de cuota anual parametrizada con emisión mensual.
- [ ] Acordar si “Al día” significa saldo cero o ausencia de deuda vencida, y si Bolsa se restringe a no morosos.
- [x] BPS/cédula: resuelto el 07/12/2026. Los socios se registran e ingresan solo con BPS (V44). En producción había al menos un socio dado de alta con cédula: V44 lo pasa a BPS provisional y el admin tiene que cargarle el BPS real y habilitarle el acceso desde Gestión de socios.
- [ ] En la versión siguiente a la que lleva V44 a producción: agregar una migración con `ALTER TABLE usuarios DROP COLUMN cedula;`. V44 la deja vacía y bloqueada, sin borrarla, porque el job `migrate` corre antes de cambiar el contenedor y la versión anterior todavía la lee (ver la sección del 07/12/2026).
- [ ] Correr en producción la consulta de cuotas emitidas antes del alta o en meses de baja (sección del 07/12/2026) y decidir qué hacer con las que aparezcan: no hay anulación de cuotas (V41).
- [ ] Aclarar el modelo de hasta cuatro rubros por perfil frente al texto original.
- [ ] Acordar filtros propios del modal Excel frente a heredar los del listado y directorio de activos frente a todos los socios.
- [ ] Resolver las brechas de RF-18 y RNF-03/RNF-06 sin declararlas probadas por otras funciones.
- [ ] Corregir “SMTP (Gmail API)” para distinguir protocolos y alcance de integración.

## 3. Estrategia: pirámide por fases

1. **Unitarias, mayoría:** reglas pequeñas, rápidas y deterministas.
2. **Integración/API:** contratos HTTP, permisos, transacciones, PostgreSQL, migraciones y SMTP capturado.
3. **E2E smoke:** pocos recorridos de alto valor con navegador, frontend y backend reales.
4. **Manual/UAT:** servicios externos y aceptación del usuario, con evidencia.

Prioridades: **P0** bloquea la entrega; **P1** completa la regresión funcional; **P2** profundiza la evaluación.

### Automatización primero y asistencia de IA

Objetivo: automatizar toda verificación repetible que aporte evidencia del requisito, dejando intervención humana para aceptación y comprobaciones externas. No fijar un porcentaje de automatización o cobertura sin inventariar primero los casos; un porcentaje alto no demuestra cumplimiento de la letra.

| Bloque | Automatización propuesta | Intervención humana residual |
|---|---|---|
| Reglas de negocio | JUnit/Vitest/Node con casos parametrizados, límites temporales, importes y permisos. | Validar resultados esperados contra RF y decisiones aprobadas, no solamente contra la implementación. |
| Persistencia/API | PostgreSQL descartable + Flyway, fixtures, HTTP real, concurrencia y consultas de comprobación tras cada operación. | Revisar contratos y divergencias detectadas. |
| Correos | GreenMail: destinatarios, cantidad, asunto, HTML/texto, enlaces y fallos SMTP controlados. | Comprobar recepción/renderizado/spam en Gmail real con cuentas autorizadas. |
| Jobs | Reloj/fecha controlados y disparo del servicio; verificar BD, notificaciones y correo, incluida idempotencia. | Una comprobación del scheduler desplegado y su zona horaria en entorno autorizado. |
| Excel | Generar/descargar y leer el archivo con bibliotecas: hojas, encabezados, filas, tipos, fechas, importes y totales. | Abrir una muestra en una aplicación de planillas para compatibilidad visual. |
| Navegación y UI | Playwright con stack real, tres roles, recarga/nueva sesión, errores, doble clic, tamaños de pantalla y teclado. | Aceptación visual/usabilidad y casos de proveedor Google real. |
| Rendimiento | Escenarios reproducibles para RNF-07, muestras y aserciones contra < 2000 ms; conservar resultados del entorno usado. | Revisar representatividad y límites de la conclusión, sin extrapolar a cargas no ensayadas. |
| Evidencia | Reportes JUnit, cobertura y trazas/capturas Playwright con commits y entorno, publicados por CI. | Aprobar incidencias, cambios de alcance y aceptación final. |

Flujo de trabajo asistido por IA para cada requisito:

1. Identificar RF/RNF, evidencia de código y criterio de aceptación; separar función existente de brecha.
2. Derivar casos normales, negativos, límites y permisos. Revisar especialmente importes, fechas y resultados esperados antes de generar código.
3. Generar con IA pruebas, fixtures sintéticos y configuración mínima reutilizando las herramientas existentes.
4. Ejecutar realmente las pruebas; la IA puede interpretar fallos y proponer correcciones. No aprobar por lectura del código ni por un reporte redactado sin ejecución.
5. Si un fallo revela incumplimiento, registrarlo y resolver su alcance: no cambiar la aserción para imitar el bug, omitir el caso ni añadir reintentos para conseguir verde.
6. Conservar evidencia y relacionarla con el requisito y commits ensayados. Revisar la contribución de IA y documentarla según las reglas académicas aplicables; la aceptación sigue siendo responsabilidad del equipo.

Las aserciones deben comprobar resultados observables e independientes: importes esperados calculados para el caso, filas persistidas, respuestas HTTP, destinatarios capturados y contenido descargado. No usar la misma función productiva para calcular el esperado que se intenta verificar. Los mocks son válidos en unitarias/UI, pero no acreditan integración real.

Orden para aprovechar el tiempo:

- [ ] Primero consolidar CI y activar las suites existentes, incluidas las PostgreSQL hoy opt-in, antes de duplicar pruebas.
- [ ] Después automatizar API/SMTP/jobs/Excel: cubren muchos casos con menor mantenimiento que un recorrido de navegador por cada variante.
- [ ] Agregar los ocho smoke Playwright de este plan y ampliar solo para riesgos que no estén cubiertos por capas inferiores.
- [ ] Automatizar mediciones RNF-07 y la generación de evidencia; repetir todo ante cambios.
- [ ] Si se mantiene SAST/DAST en el alcance, configurar y ejecutar esos controles antes de declararlos cumplidos. DAST solo contra un entorno de prueba autorizado.
- [ ] Reservar una sesión UAT final y una lista corta de verificaciones externas; no repetir manualmente toda la regresión en cada entrega.

## 4. Fase 1 — Consolidar la base iniciada

### Backend — P0

- [ ] Inventariar las pruebas existentes, ejecutar la base y registrar aprobadas, fallidas y omitidas.
- [ ] Completar login por rol: credenciales incorrectas, cuenta de baja, socio moroso, cambio de contraseña y vencimiento de credenciales provisionales, respetando las reglas acordadas.
- [ ] En perfil, probar solo los campos y acciones habilitados por rol según RF-18; incluir cambio de contraseña local del postulante y no esperar silenciado de correo aún inexistente.
- [ ] Verificar saldo, pagos parciales/totales, anticipos, saldo a favor, vencimientos y límites de mes/año.
- [ ] Verificar que un inactivo con deuda pueda pagar sin reactivarse, y que un inactivo sin deuda no pueda recibir cobros.
- [ ] Verificar morosidad sin confundirla con estado de suscripción.
- [ ] Cubrir plantillas de correo: contenido esperado, empresa/oferta correctas, enlaces, HTML escapado y versión de texto.
- [ ] Revisar pruebas de Google con tokens/verificador simulados; no depender de una cuenta real en unitarias.

### Frontend — P0

- [ ] Completar el [checklist del frontend](https://github.com/Anyes05/Bolsa-de-Trabajo-frontend/blob/master/testing.md).
- [ ] Mantener “Con deuda” por saldo positivo, incluyendo inactivos; excluir saldo cero y a favor.
- [ ] Ejecutar tanto Vitest como los tests Node, y compilar para producción.

### CI y trazabilidad — P0

#### Backend: automatización implementada y validación local (2026-11-11)

- El job `test` de `.github/workflows/ci-cd.yml` ejecuta `mvn clean verify` con un servicio `postgres:16` descartable y health check. Las seis suites `*DatabaseTest` se habilitan con una única configuración: `testJdbcUrl`, `testJdbcUser`, `testJdbcPassword`. Cada suite conserva su esquema aleatorio y sus migraciones/fixtures. No usa RDS ni secretos de producción.
- `migrate` conserva `needs: test` y `deploy` conserva `needs: [test, migrate]`. Los reportes `target/surefire-reports/` se publican con `if: always()`, incluso si Maven falla.
- GreenMail 2.1.3 es dependencia exclusiva de test. `MailNotificationServiceIntegrationTest` usa SMTP real capturado en loopback y puerto efímero, con autenticación y tiempos máximos de conexión/lectura/escritura: cinco pruebas de texto UTF-8, remitente/destinatario/Reply-To/asunto, HTML + alternativa de texto y enlace, envío al administrador, deduplicación, validaciones sin envío y error SMTP de autenticación convertido a HTTP 502.
- Validación local real con Java 21 y PostgreSQL **16.15 en Docker**: `mvn --batch-mode verify` con las propiedades anteriores y `-Duser.timezone=UTC` aprobó **99 pruebas, 0 fallos, 0 errores, 0 omitidas**, incluido empaquetado. Las seis suites PostgreSQL y las cinco pruebas SMTP se ejecutaron. Una primera ejecución detectó incompatibilidad del alias local `America/Buenos_Aires` con el servidor; usar UTC resolvió la conexión sin modificar código productivo.
- Validación local sin opt-in: `mvn --batch-mode verify` también aprobó el empaquetado, con **98 casos reportados: 68 ejecutados y 30 omitidos** (las seis suites PostgreSQL). No requiere una conexión de BD; GreenMail se ejecuta igualmente.
- El workflow está configurado, pero no se ejecutó en GitHub remoto. SMTP capturado no acredita recepción en Gmail, STARTTLS del proveedor, flujos transaccionales de comunicados/jobs ni E2E full-stack; esos puntos siguen pendientes.

Ejecución local opt-in (PowerShell, desde backend, solo contra una base **descartable** con permisos de creación de esquemas y `pgcrypto`):

```powershell
mvn --batch-mode verify "-Duser.timezone=UTC" "-DtestJdbcUrl=jdbc:postgresql://127.0.0.1:5432/ccisj_test" "-DtestJdbcUser=ccisj_test" "-DtestJdbcPassword=ccisj_test"
```

Los nombres anteriores por suite (`photoTestJdbcUrl`, `rf23TestJdbcUrl`, `singleCvTestJdbcUrl`, `cajaTestJdbcUrl`, `subscriptionTestJdbcUrl`, `offerVisibilityTestJdbcUrl`) se reemplazan por `testJdbcUrl`. Usuario/contraseña predeterminados: `ccisj_test` / `ccisj_test`, exclusivamente para esta base desechable. Sin `testJdbcUrl`, `mvn verify` conserva la ejecución local opt-in: omite las seis suites de BD y ejecuta el resto, incluido GreenMail, sin requerir Docker ni proveedor SMTP externo.

- [ ] Ejecutar pruebas y build en pull requests de ambos repositorios.
- [ ] Evitar que una falla de tests permita continuar con publicación/despliegue.
- [ ] Publicar reportes de pruebas; agregar cobertura y definir un umbral inicial a partir de una medición real.
- [ ] Crear matriz RF → casos de prueba → resultado → evidencia; confirmar cobertura de todos los RF, no solo de los cambios recientes.
- [ ] Asignar responsable y fecha a cada bloque pendiente.

**Salida de fase:** base de pruebas verde, sin omisiones no explicadas y con las reglas críticas identificadas.

## 5. Fase 2 — Integración/API y E2E smoke

### Entorno aislado — P0

- [ ] Crear configuración de testing sin credenciales ni endpoints de producción.
- [ ] Levantar PostgreSQL de prueba en Docker/GitHub Actions y ejecutar Flyway sobre una base descartable.
- [ ] Crear fixtures sintéticos para ADMIN, SOCIO activo/moroso/inactivo y POSTULANTE, con y sin deuda/CV/postulaciones.
- [ ] Iniciar GreenMail como servidor SMTP de pruebas y configurar el backend para enviar exclusivamente a ese servidor.
- [ ] Aislar archivos/fotos/CV con almacenamiento de prueba o dobles controlados, nunca con el bucket de producción.
- [ ] Configurar jobs con reloj controlable o disparo de prueba; no esperar días ni cambiar el reloj del servidor.
- [ ] Adaptar en el perfil SMTP de pruebas autenticación, STARTTLS y confianza TLS al servidor GreenMail; no reutilizar ciegamente la confianza fija de Gmail.
- [ ] Preparar arranque y health checks de backend/frontend, limpieza y repetibilidad.
- [ ] Habilitar explícitamente en CI las suites PostgreSQL existentes; registrar fallos y pruebas omitidas.

### Integración/API — P0/P1

- [ ] Probar HTTP real: validaciones, códigos de estado, sesión y autorización; negar acceso entre roles y entre socios propietarios distintos.
- [ ] Cobros: persistencia, deuda restante, histórico, doble envío concurrente, rollback y baja preservada.
- [ ] Suscripciones: alta/baja/reingresos, fecha manual, programación futura, cancelación, ejecución única y conservación de pagos/deudas.
- [ ] Ofertas: alta, edición, publicación, pausa, cierre y vencimiento; titularidad y restricciones.
- [ ] Nombre de empresa: visible por defecto, reservado en ofertas/Mis postulaciones cuando corresponda y real en notificaciones/correos.
- [ ] Postulación: perfil propio visible con CV, duplicados, oferta cerrada y respuesta persistida.
- [ ] CV único: carga manual/archivo, reemplazo confirmado, borrado y referencias de postulaciones.
- [ ] RF-23: pausa persistida, ocultamiento para socios y visibilidad para ADMIN, sin perder configuraciones individuales.
- [ ] Fotos de los tres roles: guardar, recuperar tras nueva sesión y eliminar.
- [ ] Comunicados y selección/no selección: capturar destinatario, asunto, HTML/texto y notificación asociada mediante GreenMail.
- [ ] Simular fallo SMTP y verificar el comportamiento transaccional definido, sin respuestas de éxito engañosas.
- [ ] Importación masiva: filas válidas/inválidas, duplicados, datos ficticios y habilitación del acceso.
- [ ] Migraciones: base nueva y actualización desde una versión anterior con datos representativos.

### Playwright smoke — P0

La suite debe usar frontend y backend reales contra PostgreSQL/GreenMail de prueba. Los mocks de navegador sirven para pruebas de UI, pero no sustituyen estos E2E.

| ID | Recorrido | Resultado esperado |
|---|---|---|
| E2E-01 | Login local de ADMIN, SOCIO y POSTULANTE | Cada rol llega a su módulo y no accede al ajeno. |
| E2E-02 | ADMIN filtra “Con deuda” e “Inactivo” | Resultados coherentes con saldo/estado, incluido inactivo con deuda. |
| E2E-03 | ADMIN registra cobro parcial y total de inactivo | Saldo persistido; botón desaparece al saldar; cuenta sigue inactiva. |
| E2E-04 | SOCIO publica oferta con nombre visible/reservado | POSTULANTE ve el nombre o “Empresa reservada”, según la opción guardada. |
| E2E-05 | POSTULANTE se postula con perfil y CV | Figura en Mis postulaciones y en postulaciones recibidas del socio; no se duplica. |
| E2E-06 | SOCIO comunica selección y no selección | Campana y correo capturado identifican empresa/oferta correctas. |
| E2E-07 | Usuario recibe comunicado con pop-up obligatorio | Bloquea según la regla acordada y no reaparece tras completarlo. |
| E2E-08 | POSTULANTE pausa/reanuda búsqueda | Persiste tras recargar; cambia la visibilidad para SOCIO, no para ADMIN. |

- [ ] Implementar estos recorridos y ejecutarlos en GitHub Actions con fixtures independientes.
- [ ] Guardar reportes, trazas y capturas ante fallos, sin tokens ni datos personales reales.
- [ ] Evitar esperas arbitrarias y reintentos que oculten fallas; usar condiciones observables.

**Salida de fase:** integración y smoke verdes en CI, desde una base limpia, sin RDS de producción ni correos reales.

## 6. Manual/UAT — P0/P1

- [ ] Google OAuth real: login, registro, vínculo, cancelación y errores; usar cuentas de prueba autorizadas.
- [ ] Gmail real: comprobar recepción, remitente, contenido, botones y carpeta de spam con destinatarios de prueba.
- [ ] Abrir una muestra de Excel en una aplicación de planillas para compatibilidad visual; verificar automáticamente filas, fechas, importes y totales en la suite.
- [ ] Revisar aceptación visual en escritorio y móvil; automatizar previamente formularios, campana, modales y estados vacío/cargando/error.
- [ ] Comprobar activación y zona horaria del scheduler en entorno autorizado; los límites, efectos e idempotencia de aniversarios/retención se verifican automáticamente con tiempo controlado.
- [ ] Realizar UAT por rol con representantes del equipo/CCISJ y registrar aceptación o incidencias.

Las pruebas manuales con proveedores reales complementan GreenMail; no se ejecutan como envíos masivos desde CI. Cualquier comprobación en producción requiere autorización y no debe alterar registros reales del padrón.

## 7. Fase 3 — Profundización

- [ ] **P1:** límites de retención (dos meses, gracia, confirmación y ocultamiento), zona horaria Uruguay y cambios de fecha.
- [ ] **P1:** idempotencia de aniversarios, avisos y reingresos; recuperación tras caída y reejecución.
- [ ] **P1:** carreras entre cobros, reemplazos de CV, baja/reactivación y postulaciones duplicadas.
- [ ] **P1 / RNF-07:** medir filtrado de Caja, consultas contables y carga del catálogo; el requisito fija **< 2000 ms**, no un umbral libre a definir.
- [ ] **P1 / RNF-07:** fijar dataset, hardware/red, concurrencia, caché y cantidad de repeticiones antes de medir; separar latencia API y tiempo hasta UI utilizable. En filtro local de Caja medir desde la entrada/clic hasta la actualización renderizada.
- [ ] **P1 / RNF-07:** registrar muestras, máximo, mediana y p95, incluidos arranque frío/caliente. Cualquier muestra >= 2000 ms incumple el texto estricto bajo el escenario definido; un promedio o p95 favorable no demuestra por sí solo cumplimiento universal.
- [ ] **P2:** performance adicional de importación/exportación con volumen sintético representativo, sin atribuirles el umbral RNF-07 si no están en su alcance.
- [ ] **P2:** comprobar ausencia de degradación evidente, errores no controlados y crecimiento ilimitado de elementos UI.

## 8. Ejecución actual

Desde la raíz del backend:

```powershell
mvn --batch-mode clean verify
```

Las suites de base de datos tienen activación explícita:

| Suite | Propiedad JVM |
|---|---|
| ProfilePhotoDatabaseTest | `photoTestJdbcUrl` |
| PostulanteDisponibilidadDatabaseTest | `rf23TestJdbcUrl` |
| SingleCvDatabaseTest | `singleCvTestJdbcUrl` |
| SocioSubscriptionDatabaseTest | `subscriptionTestJdbcUrl` |
| CajaInactivePaymentsDatabaseTest | `cajaTestJdbcUrl` |
| OfertaCompanyVisibilityDatabaseTest | `offerVisibilityTestJdbcUrl` |
| SocioSoloBpsMigrationDatabaseTest | `testJdbcUrl` (la misma base que la caja negra; crea y borra esquemas propios) |

Antes de ejecutarlas, revisar en cada fixture la base/usuario de prueba que espera. No basta con pasar una URL ni deben apuntar a producción. La unificación de esa configuración y su provisión automática forma parte de Fase 2.

Ejemplo de estructura, reemplazando el marcador por una URL exclusivamente de pruebas:

```powershell
mvn "-Dtest=OfertaCompanyVisibilityDatabaseTest" "-DofferVisibilityTestJdbcUrl=<URL_JDBC_DE_PRUEBA>" test
```

Los comandos Playwright/GreenMail se documentarán al implementar su configuración; todavía no son comandos disponibles garantizados.

## 9. Evidencia y criterio de cierre

Para cada ejecución registrar: caso/RF, fecha, responsable, commits de ambos repositorios, entorno, datos sintéticos, pasos, resultado esperado/obtenido, evidencia e incidencia asociada.

| Caso/RF | Prioridad | Responsable | Resultado | Evidencia/incidencia |
|---|---|---|---|---|
| Por completar | P0/P1/P2 | Por asignar | Pendiente/Aprobado/Fallido/Bloqueado | Enlace a reporte, captura o issue |

La etapa se considera completa cuando:

- [ ] Todos los P0 pasan y no hay defectos críticos ni altos abiertos.
- [ ] Los RF tienen trazabilidad a pruebas y evidencia.
- [ ] Cada RF/RNF parcial o no encontrado tiene implementación completada o una modificación de alcance aprobada. No declarar cumplimiento total mientras haya brechas sin resolver.
- [ ] RNF-07 tiene mediciones contra < 2 s y RNF-03/RNF-04 tienen evidencia externa cuando corresponda; ausencia de evidencia no equivale a aprobación.
- [ ] Las suites unitarias, de integración y smoke corren repetiblemente en CI; las omisiones están justificadas.
- [ ] La entrega real por Gmail y Google OAuth tienen evidencia manual.
- [ ] Se revisaron Excel, jobs y flujos de los tres roles.
- [ ] Los defectos restantes están priorizados, con responsable y aceptación explícita del riesgo.
- [ ] Se ejecutó la regresión final sobre los commits candidatos a entrega y se archivó el informe de resultados/UAT.

Este plan no modifica funcionalidades ni declara aprobadas las tareas pendientes.
# Reset operacional opt-in (14/11/2026)

Procedimiento: [ops/reset/README.md](ops/reset/README.md). Validación inicial en
PostgreSQL 16 Docker local descartable:
migraciones Flyway V1–V40 reales, reset dry-run/commit, validate/migrate posterior
y reinvocación de `BootstrapUsers`; ADMIN íntegros (password/foto), rubros e historial
idénticos, resto vacío y triggers contables restaurados. Guardas: target incorrecto,
tabla desconocida, trigger deshabilitado y ruta ajena abortan sin limpiar datos.

```powershell
# Solo entorno descartable: nombre/puerto exigidos por el test; credenciales sintéticas.
docker run --detach --name ccisj-reset-verification -e POSTGRES_USER=ccisj_test -e POSTGRES_PASSWORD=ccisj_test -e POSTGRES_DB=reset_verification -p 127.0.0.1:55439:5432 postgres:16-alpine
mvn -q "-Dtest=OperationalResetDatabaseTest" "-DresetDisposableDatabase=true" "-DtestJdbcUrl=jdbc:postgresql://127.0.0.1:55439/reset_verification" test
.\ops\reset\Test-S3.ps1
docker rm --force ccisj-reset-verification
```

El test BD requiere base nueva/vacía; repetir recreando únicamente ese contenedor
de prueba. No habilitar `resetDisposableDatabase` contra servidores existentes.
`Test-S3.ps1` usa dobles de AWS y elimina sus archivos sintéticos al terminar.
No requiere SDK nuevo ni credenciales AWS. La validación no autoriza el reset real.

Resultado adicional: wrapper `Reset-Database.ps1` probado en ese PostgreSQL local
con `pg_dump -Fc`, restauración real en segunda BD descartable, dry-run y commit;
recibos JSON válidos y hash de backup presente. `mvn -q test`: sin fallos
(los tests BD opt-in permanecen omitidos salvo ejecución explícita anterior).

Posteriormente se ejecutó la limpieza autorizada sin respaldo del 14/11/2026;
resultado operacional en el procedimiento enlazado. La herramienta usa psql,
no una migración Flyway destructiva. Los manifiestos reales no se versionan.

## Cobertura 100% de líneas — 23/11/2026

Medición local con `mvn --batch-mode clean verify` y PostgreSQL 16 de prueba en Docker
(`-DtestJdbcUrl=jdbc:postgresql://127.0.0.1:55432/ccisj_test`), sin exclusiones de JaCoCo:

| Métrica | Cubierto | Total | Porcentaje |
|---|---:|---:|---:|
| Líneas | 3906 | 3906 | 100% |
| Ramas | 1724 | 1734 | 99,42% |

**529 tests**, 0 fallos, 1 omitido (reset destructivo opt-in). Partida del mismo día: 64% de líneas.

- Local en Windows: el puerto 5432 suele estar ocupado por un PostgreSQL instalado, por eso
  el contenedor usa 55432. Además se necesita `JAVA_TOOL_OPTIONS=-Duser.timezone=America/Montevideo`:
  la JVM envía `America/Buenos_Aires` y PostgreSQL 16 rechaza esa zona.
- Las 10 ramas restantes son condiciones defensivas que no se pueden alcanzar
  (ej. `user != null` cuando el llamador ya lo garantiza).
- Cambios de producción hechos junto con los tests:
  - Se quitó código muerto: `return null` y `case` inalcanzables, y `FictionalCounters` sin uso.
  - `PUT /postulante/datos-personales`: los campos obligatorios vacíos ahora dan 400 en lugar
    de 500 (NOT NULL), y una cédula duplicada da 409.
  - `CvService`: devuelve 404 en lugar de NPE si el perfil desaparece durante la subida, y el
    estado civil se detecta aunque tenga tildes.
  - Importación de socios: una fila que falla al guardar cuenta como error en el resumen.

## Cobertura tras la paginación en el servidor — 23/11/2026

Con la paginación incorporada: **618 tests**, 0 fallos, 1 omitido. JaCoCo: **4045/4045 líneas (100%)**
y 1845/1861 ramas (99,1%). Las líneas nuevas de los listados paginados se cubren con
`PaginacionCajaNegraTest` (ver `testing-caja-negra.md`) y `ApplicantListingCoverageTest`.

Si el reporte muestra de golpe cientos de líneas sin cubrir y el log de Maven dice
`Execution data ... does not match`, no es una caída de cobertura: el IDE (extensión Java de
VS Code) recompiló `target/classes` mientras corrían los tests. Hay que repetir con el IDE sin
compilar, o correr `mvn verify` en una copia del repo.

## Socios solo con BPS — 07/12/2026

Los socios se registran e ingresan **solo con su número de BPS**. Se quitó la opción de registrarlos
con cédula. La cédula de una persona física se puede seguir cargando en el campo RUT/Cédula, que es
solo un dato fiscal.

Controles, de afuera hacia adentro:

| Capa | Qué hace | Prueba |
|---|---|---|
| DTO del alta | Lista blanca: 9 dígitos o más, solo números, puntos, guiones y espacios, hasta 30 caracteres. Una cédula (7 u 8 dígitos), letras, `;`, `<` o `>` dan 400. | `SocioCreateDTOValidationTest` |
| Servicio | Normaliza a dígitos y vuelve a validar (400). Un BPS repetido da 409. El correo de credenciales muestra el BPS como usuario. | `SocioServiceCoverageTest` |
| Ingreso | El socio se busca solo por BPS. Una cédula u otro número da 401 con el mismo mensaje que una clave incorrecta. | `AuthServiceAccountTest` |
| Base (V44) | `socio_requiere_bps_check`: un socio sin BPS no entra aunque se saltee la API. `usuario_sin_cedula_check`: la columna `cedula` no acepta datos. | `SocioSoloBpsMigrationDatabaseTest` (PostgreSQL) |
| API completa | Alta válida, BPS repetido, cédula como BPS, formato anterior y alta sin datos. | CN-API-20 (`testing-caja-negra.md`) |

V44 en producción:

- Corre en el job `migrate` del pipeline, contra RDS, antes del deploy.
- **Primer intento (07/12/2026):** la primera versión de V44 se detenía ante cualquier cédula de
  ingreso, y en producción frenó con "Hay usuarios con cédula de ingreso cargada". Flyway revirtió
  todo y el deploy no corrió. Según el historial de git, el único código que guardó esa cédula fue
  el alta de socio con "Registrar con: Cédula", así que había al menos un socio dado de alta así.
- **Versión actual:** cada socio dado de alta con cédula pasa a un BPS provisional (`97` + id del
  usuario, 12 dígitos; la carga masiva usa `99`). El campo queda marcado como dato provisional y el
  ingreso, bloqueado. El admin lo encuentra en Gestión de socios con la marca "Datos incompletos",
  carga el BPS real y usa "Habilitar acceso y enviar clave": el socio recibe una clave provisional
  con su BPS como usuario. La clave anterior y el resto de la cuenta no cambian hasta ese momento.
- Sigue deteniéndose y revirtiendo todo si encuentra algo que no puede resolver solo: una cédula en
  un usuario que no es socio, un socio con cédula sin ficha de socio, un socio sin BPS ni cédula o
  un BPS provisional que ya está en uso. El deploy no sigue y la base queda como estaba.
- No borra la columna `cedula`: la deja vacía y bloqueada. Entre el job `migrate` y el arranque del
  contenedor nuevo sigue corriendo la versión anterior, que la lee. Si se borrara, todos los ingresos
  fallarían en ese intervalo, y si el deploy fallara no se podría volver a la imagen anterior.
  Se borra en la versión siguiente (pendiente anotado en 2.2).

Resultados en esta máquina, sin base de datos:

- `mvn test`: 651 pruebas, 0 fallos, 0 errores, 105 omitidas (las que necesitan PostgreSQL). La
  primera corrida con `mvn verify` dio 646 y 100 omitidas, antes de sumar los casos de la migración.
  El paso de empaquetado no corrió en modo offline porque `plexus-archiver` no está en la caché
  local de Maven. Es un problema de esta máquina; CI lo descarga.
- JaCoCo sin PostgreSQL: 3945/4203 líneas (93,9%) y 1805/1892 ramas (95,4%). Todo lo que cambió
  en este ajuste quedó cubierto. Las líneas sin cubrir son las que solo recorren las pruebas con
  base (caja negra y suites `*DatabaseTest`), como el registro de postulantes. La cobertura con
  todas las pruebas se mide en CI.
- `SocioSoloBpsMigrationDatabaseTest` y CN-API-20 no se ejecutaron acá porque necesitan PostgreSQL.
  Corren en el job `test` de CI, que va antes del job `migrate`: si fallan, producción no se toca.
  En el primer intento pasaron en CI. La prueba de migración cubre la conversión a BPS provisional
  usando los socios de demostración que carga V4 (111111111 y 123456789), y para los socios nuevos
  usa otros BPS, para no chocar con su unicidad.
- Corrección en las pruebas: cada una de las 7 clases de caja negra lleva ahora su propia condición
  `@EnabledIfSystemProperty`. Antes, sin base de datos, `mvn test` daba 90 errores en lugar de
  omitirlas. Detalle en `testing-caja-negra.md`.

## Facturación sin cuotas anteriores al alta ni de meses de baja — 07/12/2026

Hallazgo de la prueba local de punta a punta del apartado de admin (07/12/2026). La facturación
corre todos los días y cobra el mes anterior a cada socio activo que todavía no tiene esa cuota
(CS32a), para recuperarse si el servidor estuvo apagado el día 1. Por eso:

- Un socio dado de alta hoy recibía la cuota del mes anterior, cuando todavía no era socio.
- Un socio que reingresaba hoy recibía la cuota del mes anterior, en el que estaba de baja. Esto
  contradice CS9 ("no emite cuotas retroactivas").

**Regla nueva (decisión del equipo, 07/12/2026):** la facturación de un mes incluye a un socio solo si
su fecha de alta y su último reingreso son, a más tardar, el último día de ese mes. El mes del alta y
el del reingreso se cobran; el de la baja sigue sin cobrarse, como antes. Los reintegros del mes
siguen la misma regla, y la morosidad se sigue recalculando a todos los socios activos. La regla está
en `TarifaService.generarFacturacion`, que usan la tarea diaria y el endpoint del admin
(`POST /admin/tarifas/facturacion`). En la respuesta, `sociosActivos` cuenta solo a los socios de ese mes.

Se usa la fecha del último reingreso, y no el estado del socio al cierre según las bajas del
historial, porque algunas bajas no tienen la fecha real: la importación del padrón registra la baja
de un socio inactivo con la fecha de la importación. Consecuencia: si alguna vez se factura a mano un
mes viejo, no se le cobra a quien tuvo una baja y un reingreso después de ese mes, aunque ese mes
estuviera activo.

| Capa | Qué hace | Prueba |
|---|---|---|
| Servicio | Filtra por fecha de alta y último reingreso antes de crear cuotas y reintegros. | `TarifaServiceTest`: alta el último día del mes y alta al mes siguiente; reingreso en el mes, al mes siguiente y uno viejo |
| Consulta | `SocioSubscriptionHistory.lastReentries` trae el último reingreso de cada socio en una sola consulta. | `SocioSubscriptionDatabaseTest` (PostgreSQL) |
| Recorrido real | Baja en septiembre, reingreso y alta el 11/11, y un socio importado como inactivo que reingresa. La corrida de octubre no les cobra; la de noviembre sí. | `SocioSubscriptionDatabaseTest.billingSkipsMonthsBeforeAltaAndWhileInactiveBeforeReentry` |
| API completa | Socio antiguo, alta de hoy y reingreso de hoy, con dos corridas del mes anterior. | CN-API-36 (`testing-caja-negra.md`) |

Resultados en esta máquina, con PostgreSQL 17 embebido en el puerto 55432:

- `mvn test` con `-DtestJdbcUrl`: 708 pruebas, 0 fallos, 0 errores y 1 omitida a propósito (el
  reset destructivo). Incluye las 91 de caja negra.
- Las pruebas nuevas detectan el error: con el filtro desactivado fallan las tres y el resto pasa.
  `TarifaServiceTest` da 6 cuotas en lugar de 4, `SocioSubscriptionDatabaseTest` encuentra la cuota
  de octubre del socio que reingresó en noviembre, y CN-API-36 falla.
- La prueba de punta a punta del admin, repetida sobre una base nueva, dio 116 verificaciones y 111
  correctas. Las dos fallas de facturación quedaron resueltas. Las 5 que siguen son otras, ya
  informadas y fuera de este cambio: comunicados a postulantes y a "todos", historial de comunicados
  sin destinatarios, facturar el mes en curso antes de que termine, y rubros que solo cambian un tilde.

Cuotas ya emitidas: las cuotas no se pueden anular (V40/V41), así que las que se hayan emitido mal en
producción antes de este cambio siguen ahí. Esta consulta, de solo lectura, las encuentra. Las
reemisiones posteriores a un reingreso se reconocen por la fecha de emisión del historial contable:
V40 (historial contable) y V35 (reingresos) llegaron juntas el 11/11/2026, así que todo reingreso
tiene sus emisiones posteriores registradas.

```sql
SELECT 'Mes anterior al alta' AS motivo, s.id AS socio_id, s.razon_social, s.fecha_alta AS fecha_referencia,
       c.periodo, c.monto, c.estado,
       (h.registrado_en AT TIME ZONE 'America/Montevideo')::date AS emitida
FROM cuotas c
JOIN socios s ON s.id = c.socio_id
LEFT JOIN historial_contable h ON h.entidad = 'CUOTA' AND h.entidad_id = c.id AND h.tipo = 'EMISION'
WHERE c.periodo < date_trunc('month', s.fecha_alta)::date
UNION ALL
SELECT 'Mes anterior a un reingreso, emitida después', s.id, s.razon_social, r.fecha,
       c.periodo, c.monto, c.estado,
       (h.registrado_en AT TIME ZONE 'America/Montevideo')::date
FROM cuotas c
JOIN socios s ON s.id = c.socio_id
JOIN historial_contable h ON h.entidad = 'CUOTA' AND h.entidad_id = c.id AND h.tipo = 'EMISION'
JOIN socio_historial_suscripcion r ON r.socio_id = c.socio_id AND r.tipo = 'REINGRESO'
WHERE c.periodo < date_trunc('month', r.fecha)::date
  AND (h.registrado_en AT TIME ZONE 'America/Montevideo')::date >= r.fecha
ORDER BY 3, 5;
```

La columna `emitida` es el día en que se emitió la cuota (vacía en las emitidas antes del historial
contable, V40). Una fila emitida **después** del despliegue de este arreglo indica que la regla no se
está aplicando. Las anteriores son las que emitía el código viejo.

Se probó en local sobre la base de la prueba de punta a punta. Con el arreglo no devuelve filas. En una
transacción que después se deshizo (rollback), se simularon las dos cuotas que emitía el código anterior,
una de un alta de hoy y una de un reingreso de hoy: la consulta encuentra las dos, con la fecha de
emisión. Qué hacer con las que aparezcan en producción queda pendiente de la política de conciliación
(RF-05).

## Facturación solo de meses vencidos y rubros repetidos por tildes — 07/12/2026

Otras dos fallas de la misma prueba de punta a punta del admin:

- **Se podía facturar el mes en curso.** `POST /admin/tarifas/facturacion` aceptaba cualquier
  período: el 07/12 creó las cuotas de diciembre para todos los socios activos. Contradice CS32a
  ("el CCISJ cobra a mes vencido: la cuota de noviembre se genera el 1 de diciembre"). La pantalla no
  usa ese endpoint (anexos, tabla de endpoints), pero la API lo permitía. Ahora un período que todavía
  no terminó (el mes en curso o uno futuro) da 400 y no crea nada. La tarea diaria siempre factura el
  mes anterior, así que no cambia.
- **Se podían crear rubros que solo cambian una tilde.** Con «QA Rubro Prueba» creado, «QA Rubró
  Prueba» daba 201: la comparación ignoraba mayúsculas pero no tildes. CS17 pide validar que el nombre
  "no esté repetido". Ahora el nombre se compara sin mayúsculas, tildes ni espacios de más (la misma
  normalización que la búsqueda de los listados) contra todos los rubros, activos o no, al crear y al
  renombrar. El 409 nombra el rubro existente y, si está desactivado, pide reactivarlo.

| Capa | Qué hace | Prueba |
|---|---|---|
| Servicio de facturación | Rechaza con 400 un período desde el mes en curso en adelante, antes de tocar la caja. | `TarifaServiceTest`: 1° y 31 de diciembre, el día de hoy y enero, con hoy = 07/12/2026 |
| Recorrido real | Con el reloj en noviembre, facturar noviembre da error; el 1/12 sí se factura. | `SocioSubscriptionDatabaseTest` (PostgreSQL) |
| API de facturación | Valores límite: mes anterior 201; mes en curso (1° y último día) y mes siguiente 400, sin cuotas creadas. | CN-API-37 (`testing-caja-negra.md`) |
| Servicio de rubros | Repetido sin tilde, en mayúsculas o con espacios de más; contra un rubro desactivado; renombrar corrigiendo la tilde propia (vale) o copiando otro rubro (409). | `RubroAdminServiceTest` |
| API de rubros | Las mismas particiones contra la aplicación completa. | CN-API-38 (`testing-caja-negra.md`) |

Las pruebas que facturaban años futuros para no chocar con otras (CN-API-34 con 2031,
`HistorialContableDatabaseTest` con 2098) pasaron a años pasados propios (2022 y 2021), con un socio
que ya era socio en ese año.

Resultados en esta máquina, con PostgreSQL 17 embebido en el puerto 55432:

- `mvn test` con `-DtestJdbcUrl`: 713 pruebas, 0 fallos, 0 errores y 1 omitida a propósito (el
  reset destructivo). Incluye las 93 de caja negra.
- Las pruebas nuevas detectan los errores. Con las dos correcciones desactivadas a propósito, de las
  24 pruebas de esas cinco clases fallan 5 y el resto pasa: `TarifaServiceTest` y
  `SocioSubscriptionDatabaseTest` (facturar el mes en curso no da error), `RubroAdminServiceTest`
  («Construccion» se guarda aunque exista «Construcción»), CN-API-37 y CN-API-38.
- La prueba de punta a punta del admin, repetida sobre una base nueva, dio 116 verificaciones y 113
  correctas: el rubro que solo cambia una tilde da 409 y facturar el mes en curso da 400. Las 3 fallas
  que quedan son de comunicados (a postulantes, a "todos" y el historial sin destinatarios), ya
  informadas y fuera de este cambio. Esa prueba simulaba la corrida del 1° de enero facturando
  diciembre, que ahora se rechaza: se cambió para que el reintegro empiece el mes anterior y se
  facture ese mes.

## Conexión SSH del pipeline del backend — 07/12/2026

El push de `4bca8cb` falló en GitHub Actions en un paso que empieza con `mkdir -p ~/.ssh`, con
`exit code 1` y sin ningún otro mensaje. Los jobs `migrate` (túnel a RDS) y `deploy` corrían
`ssh-keyscan` una sola vez, con el tiempo de espera por defecto (5 s). Si la regla SSH recién abierta
para el runner, o el sshd de la EC2, tardaban en responder, no obtenía la clave del host, no imprimía
nada y el paso terminaba con 1. La EC2 estaba encendida y con la IP del workflow: respondía en los
puertos 80 y 443. El frontend ya lo había resuelto el 09/11/2026 en `deploy-ecr.yml`. Ahora los dos
pasos del backend hacen lo mismo: hasta 6 intentos de 10 s, con 5 s entre uno y otro, y si no hay
respuesta muestran un error que dice qué revisar.

Verificación local con Git Bash (OpenSSH 10), el mismo `bash --noprofile --norc -eo pipefail` de
GitHub Actions y un HOME temporal:

| Caso | Resultado |
|---|---|
| Línea anterior contra un host que no responde (192.0.2.1) | `exit 1` a los 5 s y sin ningún mensaje: reproduce el error del CI |
| Bloque nuevo contra un host que responde por SSH (github.com) | Obtiene la clave en el primer intento y sigue |
| Bloque nuevo contra un host que no responde | 6 intentos en 85 s, después `::error::` con qué revisar, y `exit 1` |

El YAML se leyó con js-yaml y los scripts completos de los dos pasos pasaron `bash -n`. Falta verlo en
GitHub: el próximo push corre el pipeline completo.
