package uy.ccisj.api.auth;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record RegisterApplicantRequest(
        @NotBlank @Size(max = 160) String fullName,
        @NotBlank @Pattern(regexp = RegistrationFormat.CEDULA, message = RegistrationFormat.CEDULA_MESSAGE) String identityCard,
        @NotBlank @Pattern(regexp = RegistrationFormat.TELEFONO, message = RegistrationFormat.TELEFONO_MESSAGE) String phone,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = PasswordPolicy.REGEX, message = PasswordPolicy.MESSAGE) String password,
        @NotBlank @Size(max = 120) String residenceArea,
        @NotBlank @Size(max = 120) String profileName,
        @NotEmpty @Size(max = 4, message = "Puedes seleccionar como máximo 4 rubros") List<@NotBlank String> sectors,
        @Pattern(regexp = "FULL_TIME|PART_TIME") String availability,
        boolean hasVehicle,
        @Size(max = 200) String latestJob,
        @Size(max = 4000) String experienceDescription,
        @AssertTrue(message = "Debés aceptar los términos y condiciones") boolean acceptedTerms) {
}