package uy.ccisj.api.socio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Alta de socio por el administrador. El socio se registra siempre con su número de BPS,
 * que es su usuario de ingreso (no existe la opción de registrarlo con cédula).
 */
public record SocioCreateDTO(
        @NotBlank(message = "El número de BPS es obligatorio")
        @Size(max = 30, message = "El número de BPS es demasiado largo")
        @Pattern(regexp = SocioCreateDTO.BPS, message = SocioCreateDTO.BPS_MESSAGE)
        String bps,
        @NotBlank(message = "El correo es obligatorio") @Email(message = "El correo no es válido") @Size(max = 254) String email,
        @NotBlank(message = "La razón social es obligatoria") @Size(max = 200) String razonSocial,
        @NotBlank(message = "El RUT o la cédula es obligatorio") @Size(max = 20, message = "El RUT o la cédula es demasiado largo") String rut,
        @NotBlank(message = "El teléfono es obligatorio") @Size(max = 40) String telefono,
        @Size(max = 254) String emailContacto,
        @NotBlank(message = "La calle es obligatoria") @Size(max = 160) String calle,
        @Size(max = 20) String numero,
        @NotBlank(message = "La localidad es obligatoria") @Size(max = 120) String localidad,
        @NotNull(message = "El rubro es obligatorio") Long rubroId,
        boolean esDirectivo,
        @JsonDeserialize(using = FlexibleLocalDateDeserializer.class) LocalDate fechaAlta,
        @NotNull(message = "La fecha de aniversario es obligatoria")
        @JsonDeserialize(using = FlexibleLocalDateDeserializer.class) LocalDate fechaAniversario) {

    /** Lista blanca: solo números (con puntos, guiones o espacios como separadores) y al menos 9 dígitos. */
    public static final String BPS = "^(?=(?:\\D*\\d){9,}\\D*$)[0-9.\\-\\s]+$";
    public static final String BPS_MESSAGE = "El número de BPS debe tener al menos 9 dígitos (solo números)";
}
