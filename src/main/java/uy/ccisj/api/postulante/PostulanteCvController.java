package uy.ccisj.api.postulante;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/postulante/cvs")
public class PostulanteCvController {
    private final CvService cvService;

    public PostulanteCvController(CvService cvService) {
        this.cvService = cvService;
    }

    @GetMapping
    public List<CvResponse> listMyCvs(Authentication authentication) {
        return cvService.listMyCvs(authentication.getName());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CvResponse uploadCv(
            Authentication authentication,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "resumen", required = false) String resumen,
            @RequestParam(value = "perfilLaboralId", required = false) Long perfilLaboralId,
            @RequestParam(value = "reemplazar", defaultValue = "false") boolean reemplazar) {
        return cvService.uploadCv(authentication.getName(), file, resumen, perfilLaboralId, reemplazar);
    }

    @DeleteMapping("/{cvId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCv(Authentication authentication, @PathVariable Long cvId) {
        cvService.deleteCv(authentication.getName(), cvId);
    }

    @GetMapping("/{cvId}/download")
    public CvDownloadResponse downloadUrl(Authentication authentication, @PathVariable Long cvId) {
        return cvService.downloadLink(authentication.getName(), cvId);
    }

    /** PDF del CV propio, servido desde el mismo dominio para la vista previa (sin exponer S3 al navegador). */
    @GetMapping("/{cvId}/archivo")
    public ResponseEntity<byte[]> archivo(Authentication authentication, @PathVariable Long cvId) {
        var archivo = cvService.archivo(authentication.getName(), cvId);
        String nombre = archivo.nombreArchivo() == null || archivo.nombreArchivo().isBlank() ? "cv.pdf" : archivo.nombreArchivo();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(nombre, StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(archivo.contenido());
    }
}
