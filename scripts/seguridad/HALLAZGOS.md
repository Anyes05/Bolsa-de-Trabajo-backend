# Hallazgos SAST / SCA — backend

Última corrida local: **2026-11-30, ~20:58 (America/Montevideo)**, sobre `dead3b3` (master), con **Spring Boot 3.5.16**. No entra al CI.
La corrida del 2026-11-23 (Boot 3.3.3) queda abajo como histórico.
Frontend (ESLint, npm audit, Trivy del lockfile, ZAP): `Bolsa-de-Trabajo-frontend/scripts/seguridad/HALLAZGOS.md`.

## Revisión manual del 2026-12-07

Hallazgo de una revisión a mano de las migraciones, hecha durante el cambio a socios solo con BPS. No sale de ninguna herramienta.

| # | Hallazgo | Riesgo | Estado |
| --- | --- | --- | --- |
| 1 | **Cuentas de demostración con clave publicada.** `V4__seed_demo_users.sql` crea un ADMIN (`admin@ccisj.org.uy`) y dos socios (BPS 111111111 y 123456789). Sus contraseñas están escritas en el archivo, dentro del repositorio. Flyway aplica V4 en toda base que migra desde las primeras versiones, así que probablemente también corrió en producción. Nada desactiva esas cuentas ni les obliga a cambiar la clave, y `ops/reset/reset.sql` conserva a todos los ADMIN. Si siguen activas con esas claves, cualquiera con acceso al repositorio entra como administrador. El límite de intentos no ayuda, porque la clave es conocida. | Alto (CWE-798 / CWE-1392); crítico si el ADMIN sigue activo en producción | **Abierto.** No se cambió nada: primero hay que confirmar en producción si esas cuentas existen, si conservan la clave original y si alguien las usa. |

Cómo corregirlo (a decidir con el equipo):

- Si el ADMIN de demostración se usa en producción, cambiarle la clave ahora mismo.
- Agregar una migración nueva que desactive las tres cuentas (`activo = false`) o que les reemplace la clave por una aleatoria que nadie conozca. Hacerlo solo después de confirmar que los administradores reales usan otras cuentas. Exigir el cambio de clave (`debe_cambiar_password`) no alcanza: quien conoce la clave publicada podría entrar primero y elegir la nueva.
- No editar V4: Flyway rechaza una migración ya aplicada si cambia su checksum.

## Corrida del 2026-11-30

| Escaneo | Herramienta | Alcance | Resultado | Antes (23/11, Boot 3.3.3) |
| --- | --- | --- | --- | --- |
| SAST | PMD 7.7.0, `category/java/security.xml`, `-Psast`, JDK 17.0.12 | `src/main/java` | **0 violaciones** (`out/sast-pmd.xml`, 20:57:56) | 0 |
| SCA | Trivy 0.76.2 `fs` vuln + secret (base bajada en la corrida) | `pom.xml` | **38 CVE: 8 critical, 13 high, 17 medium, 0 low. 0 secretos** | 140 (12 critical, 54 high) |
| SCA | `mvn dependency:list` + OSV.dev querybatch | 164 jars `compile`/`runtime` | **13 artefactos con GHSA (30 avisos)** | 27 de 165 |

DAST: ver el informe del frontend. El 30/11 a las 21:52, ZAP contra `https://ccisj.cloud-ip.cc`: **0 FAIL, 7 WARN, 61 PASS**, sin alertas High. Ya no aparece la versión de Nginx.

`sca.ps1` se cortaba después de la primera línea de Trivy: Trivy escribe `INFO` en stderr y, con `$ErrorActionPreference = "Stop"`, PowerShell lo tomaba como error. Las dos llamadas a Trivy ahora corren con `Continue`. El resto del script no cambió.

La subida a Boot 3.5.16 bajó Trivy de 140 a 38 y OSV de 27 a 13. Lo que queda son, sobre todo, parches **más nuevos que los del BOM de 3.5.16** y cuatro versiones fijadas a mano en el `pom`.

### SCA — por artefacto

| Artefacto | Viene de | OSV | Trivy (sev. más alta) | Arreglado en | Lectura |
| --- | --- | --- | --- | --- | --- |
| `tomcat-embed-core` 10.1.55 | BOM de Boot | 7 | 5 CRITICAL, 1 HIGH, 1 MEDIUM | 10.1.56 – 10.1.59 | Los critical son bypass en autenticación **DIGEST** y **FORM**, validación SNI en HTTP/2, constraints y logs. La API usa JWT propio, sin `formLogin`/`httpBasic`, y TLS lo termina Nginx. Igual es el servidor HTTP del proceso: **subir**. |
| `spring-webmvc` 6.2.19 | BOM de Boot | 2 | 2 CRITICAL | 7.0.9 (Spring 7 / Boot 4) | CVE-2026-47884 (RCE vía `XsltView`) y CVE-2026-47890 (SSE con fragmentos). **No se usan:** ni `XsltView` ni `SseEmitter` en `src/main`. Sin parche en la línea 6.2. |
| `netty-handler` 4.1.135.Final | `netty-nio-client` del AWS SDK (runtime) | 2 | 1 CRITICAL, 1 MEDIUM | 4.1.137.Final | Bypass de ruteo SNI. Netty es el cliente **asíncrono** de AWS; la app usa el cliente S3 síncrono. Bajo impacto. |
| `netty-codec-http` / `-http2` / `netty-codec` 4.1.135.Final | Igual | 8 + 2 + 1 | HIGH (SPDY, HTTP/2, bzip2) | 4.1.136 – 4.1.137 | Mismo caso: lado servidor de Netty, que la app no levanta. |
| `jackson-databind` / `jackson-core` 2.21.4 | BOM de Boot | 9 + 2 | HIGH (DoS) y MEDIUM (`@JsonView`, `@JsonUnwrapped`, SSRF por DNS, path) | 2.21.7 | **Aplica:** la API deserializa JSON de clientes. Subir dentro de 2.21. |
| `postgresql` 42.7.3 | **Fijado en el `pom`** (`postgresql.version`) | 1 | HIGH CVE-2026-42198 | 42.7.11 | DoS del cliente con un servidor SCRAM malicioso. La base es propia; igual sale gratis subir la propiedad. |
| `guava` 33.1.0-jre | `google-api-client` 2.7.2 | 1 | HIGH CVE-2026-102554 | 33.7.2 | DoS al deserializar. La app no deserializa con Guava. |
| `poi-ooxml` 5.3.0 | **Fijado en el `pom`** | 1 | MEDIUM CVE-2025-31672 | 5.4.0 | **Aplica:** el padrón de socios se importa desde Excel (`PadronExcelParser`). Subir. |
| `commons-lang3` 3.17.0 | BOM de Boot | 1 | MEDIUM CVE-2025-48924 | 3.18.0 | Recursión en `ClassUtils.getClass`. No se llama con input externo. |
| `log4j-api` 2.24.3 | BOM de Boot (el log es Logback) | 1 | MEDIUM CVE-2026-49844 | 2.25.5 | Salida JSON de log4j. No se usa. |

Ya no aparecen `spring-security-*`, `spring-boot*`, `spring-core`, `spring-web`, `spring-expression`, `spring-data-commons`, `logback-core`, `micrometer-core` ni `netty-common`.

### Qué se podría hacer (no se aplicó)

- Subir **`postgresql.version`** a 42.7.11 y **`poi-ooxml`** a 5.4.0 en el `pom`. Son patch o minor y están fijados a mano.
- Tomcat, Jackson y Netty: esperar el próximo patch de Boot 3.5.x o fijar `tomcat.version` / `jackson-bom.version` / `netty.version` en el `pom`. Fijarlos a mano rompe la regla del 23/11 de dejar que suban con el parent.
- `spring-webmvc`: solo se cierra con Spring 7 (Boot 4). No aplica a este código.

---

# Corrida del 2026-11-23 (histórico)

Corrida local del **2026-11-23, ~22:45 (America/Montevideo)**, con Spring Boot 3.3.3.

## Qué se ejecutó

Desde la raíz de este repo:

```powershell
.\scripts\seguridad\sast.ps1
.\scripts\seguridad\sca.ps1
```

| Escaneo | Herramienta | Versión | Alcance | Resultado de la corrida |
| --- | --- | --- | --- | --- |
| SAST | PMD, ruleset `category/java/security.xml`, perfil Maven `-Psast`, `includeTests=false` | Plugin 3.26.0, PMD **7.7.0**. JDK de análisis **17.0.12** (el script apunta `JAVA_HOME` ahí; el `java` del PATH es 1.8) | `src/main/java` | Terminó. **0 violaciones.** |
| SCA | Trivy `fs` scanners `vuln` + `secret` | **0.76.2** (instalado en esta corrida) | `pom.xml` y archivos del repo | Terminó. **140 CVE** (12 critical, 54 high, 58 medium, 16 low). **0 secretos.** |
| SCA | `mvn dependency:list` + POST a `https://api.osv.dev/v1/querybatch` | Maven dependency-plugin 3.8.1, Node v22.23.2 | 165 jars `compile`/`runtime` | Terminó. **27 artefactos** con al menos un GHSA. |

DAST no se corre acá. ZAP está en el frontend. El reintento de las **23:07** contra `https://ccisj.cloud-ip.cc` terminó: **0 FAIL, 10 WARN, 58 PASS**. El high es `Server: nginx/1.30.4`. Detalle en el informe del frontend.

No se usó Semgrep, Python, Trivy contra una imagen Docker del JAR, ni OSS Index (responde 401 sin cuenta).

## Resumen

| Frente | Hallazgo | Veredicto |
| --- | --- | --- |
| PMD security | 0 | Crypto, secretos hardcodeados, random, XXE: limpio en el código propio. |
| OSV.dev | 27 / 165 jars | El parent sigue siendo **Spring Boot 3.3.3** (EOL OSS). |
| Trivy | 140 CVE sobre el mismo árbol, 12 critical | Misma causa, otra base (NVD/GHSA) y otro conteo: Trivy cuenta cada CVE, OSV cuenta artefactos. |
| Secretos en el repo | 0 | Trivy secret scanner. |

La corrección de fondo es subir Boot a **3.5.x**. Quedó **pendiente** de hablarlo con el equipo. No se tocó el parent.

## SAST — PMD

Salida que vale: `out/sast-pmd.xml` (timestamp 2026-11-23T22:47, PMD 7.7.0). El XML solo tiene el elemento raíz: ninguna `<violation>`.

El perfil `-Psast` **no estaba** en el `pom.xml` al empezar. Sin ese perfil, `pmd:pmd` usa el ruleset por defecto. Esa pasada (PMD 7.17.0) marcó **16 avisos que no son de seguridad**:

| Regla | Ruleset | Cant. | Clases |
| --- | --- | --- | --- |
| `UnnecessaryFullyQualifiedName` | Code Style | 8 | `ComunicadoService`, `RetencionPermanenciaService`, `AniversarioService`, `SocioBolsaController` |
| `CheckResultSet` | Best Practices | 6 | `AdminPostulanteController`, `CvService`, `PostulanteDatosPersonalesController`, `SocioBolsaController` |
| `CollapsibleIfStatements` | Design | 2 | `PadronExcelParser` |

Se volvió a dejar el perfil en el `pom` (solo se activa con `-Psast`, no entra a `verify` ni al CI) y se repitió el escaneo con `category/java/security.xml`. **Esa es la corrida SAST: 0.**

PMD no mira autorización en runtime (roles, CV por postulación, rate limit). Eso está en `docs/SSDLC.md` y en las pruebas de `SecurityConfig`.

## SCA — OSV.dev

`mvn dependency:list` escribió las coordenadas; `scripts/seguridad/osv-maven.mjs` consultó OSV en lotes de 40. Salida: `out/sca-osv.json`.

**165 artefactos, 27 con GHSA.** Lista completa de la corrida:

| Artefacto | GHSA (cantidad) |
| --- | --- |
| `tomcat-embed-core` 10.1.28 | 37 |
| `spring-webmvc` 6.1.12 | 15 |
| `netty-codec-http` 4.1.112.Final | 18 |
| `jackson-databind` 2.17.2 | 12 |
| `netty-codec-http2` 4.1.112.Final | 8 |
| `logback-core` 1.5.7 | 6 |
| `jackson-core` 2.17.2 | 4 |
| `netty-handler` 4.1.112.Final | 6 |
| `spring-security-web` 6.3.3 | 4 |
| `spring-data-commons` 3.3.3 | 3 |
| `spring-expression` 6.1.12 | 3 |
| `netty-codec` 4.1.112.Final | 3 |
| `spring-boot` 3.3.3 | 2 |
| `spring-core` 6.1.12 | 2 |
| `spring-web` 6.1.12 | 2 |
| `spring-context` 6.1.12 | 2 |
| `spring-security-core` 6.3.3 | 2 |
| `netty-common` 4.1.112.Final | 2 |
| `spring-boot-autoconfigure` 3.3.3 | 1 |
| `spring-security-crypto` 6.3.3 | 1 |
| `spring-boot-starter-actuator` 3.3.3 | 1 |
| `micrometer-core` 1.13.3 | 1 |
| `postgresql` 42.7.3 | 1 |
| `guava` 33.1.0-jre | 1 |
| `poi-ooxml` 5.3.0 | 1 |
| `commons-lang3` 3.14.0 | 1 |
| `log4j-api` 2.23.1 | 1 |

Los jars suben juntos con el parent de Boot. No conviene pinnearlos a mano.

## SCA — Trivy

`trivy fs --scanners vuln,secret` sobre este repo. Una fila: `pom.xml`, tipo `pom`.
**140** (CRITICAL 12, HIGH 54, MEDIUM 58, LOW 16). Secretos: **0**. JSON: `out/sca-trivy.json`.

Artefactos con al menos un CRITICAL:

| Artefacto | CVE critical que reportó | Nota |
| --- | --- | --- |
| `tomcat-embed-core` 10.1.28 | 8, entre ellos CVE-2025-24813 (RCE / divulgación en Tomcat) | Sube con Boot 3.5. |
| `spring-webmvc` 6.1.12 | CVE-2026-47884 (RCE vía el stack de Spring MVC, según el título NVD) | La UI es Vue; igual el jar está en el proceso. Sube con Boot. |
| `netty-handler` 4.1.112.Final | CVE-2026-75595 (bypass de ruteo SNI con ClientHello fragmentado) | TLS del cliente Netty. Sube con Boot. |
| `spring-security-web` 6.3.3 | CVE-2024-38821 (bypass de estáticos en **WebFlux**) | **No aplica:** la API es servlet, no WebFlux. |

HIGH que ya veníamos viendo y siguen: `jackson-databind` / `jackson-core` 2.17.2, `netty-codec-http` y `netty-codec-http2`, `spring-expression`, `spring-data-commons`, `spring-boot` 3.3.3, `postgresql` 42.7.3, `guava`, `micrometer-core`, `spring-security-crypto` (longitud de clave; la app ya exige 8+).

Trivy cuenta cada CVE. OSV cuenta cada artefacto. Por eso 140 y 27 describen el mismo Boot 3.3.3.

## Notas

- Perfil `sast` restaurado en `pom.xml` para que la próxima corrida no vuelva al ruleset de estilo.
- El JDK 21 declarado en el `pom` no es el que usó Maven en esta máquina. PMD igual analizó las fuentes.
- No se cambió `spring-boot-starter-parent` 3.3.3.
