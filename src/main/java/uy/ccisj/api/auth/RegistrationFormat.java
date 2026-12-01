package uy.ccisj.api.auth;

/** Formatos aceptados en el registro de postulantes, con mensajes pensados para el usuario. */
public final class RegistrationFormat {
    /** Entre 6 y 8 números; se aceptan puntos, guion y espacios (ej.: 4.876.543-2). */
    public static final String CEDULA = "^(?=(?:\\D*\\d){6,8}\\D*$)[0-9.\\-\\s]+$";
    public static final String CEDULA_MESSAGE =
            "La cédula debe tener entre 6 y 8 números. Podés escribirla con o sin puntos y guion.";
    /** Entre 8 y 15 números; se aceptan +, espacios, guiones y paréntesis. */
    public static final String TELEFONO = "^(?=(?:\\D*\\d){8,15}\\D*$)[0-9+()\\-\\s]+$";
    public static final String TELEFONO_MESSAGE =
            "El teléfono debe tener entre 8 y 15 números, por ejemplo 099123456.";

    private RegistrationFormat() {}
}
