package uy.ccisj.api.oferta;

public enum EstadoPostulacion {
    RECIBIDA,
    REVISADA,
    CONTACTADA,
    SELECCIONADA,
    DESCARTADA;

    /**
     * Transiciones que el socio puede hacer desde «Postulaciones de la oferta»: la postulación avanza y
     * nunca vuelve atrás; seleccionada y descartada son finales. Quedarse en el mismo estado se permite.
     */
    public boolean puedePasarA(EstadoPostulacion siguiente) {
        if (this == siguiente) return true;
        return switch (this) {
            case RECIBIDA -> siguiente == REVISADA || siguiente == DESCARTADA;
            case REVISADA -> siguiente == CONTACTADA || siguiente == SELECCIONADA || siguiente == DESCARTADA;
            case CONTACTADA -> siguiente == SELECCIONADA || siguiente == DESCARTADA;
            case SELECCIONADA, DESCARTADA -> false;
        };
    }

    /** Nombre del estado tal como lo ven el postulante y el socio. */
    public String etiqueta() {
        return switch (this) {
            case RECIBIDA -> "Recibida";
            case REVISADA -> "Revisada";
            case CONTACTADA -> "Contactada";
            case SELECCIONADA -> "Seleccionada";
            case DESCARTADA -> "Descartada";
        };
    }
}
