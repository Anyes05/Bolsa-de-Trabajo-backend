package uy.ccisj.api.socio;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Reintegro pendiente de emitir. Mes vencido: nada se carga en la cuenta al registrarlo;
 * la facturación del mes siguiente lo emite junto a la cuota del período.
 * Los {@code unico} se emiten una sola vez (reintegro puntual o cargo del mes que conserva
 * un recurrente modificado o dado de baja) y luego se eliminan.
 */
@Entity
@Table(name = "reintegros_programados")
public class ReintegroProgramado {
    public static final String PUNTUAL = "PUNTUAL";
    public static final String RECURRENTE = "RECURRENTE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "socio_id", nullable = false)
    private Socio socio;

    @Column(nullable = false, length = 200)
    private String concepto;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal monto;

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "desde_periodo", nullable = false)
    private LocalDate desdePeriodo;

    @Column(nullable = false, length = 20)
    private String tipo = RECURRENTE;

    @Column(nullable = false)
    private boolean unico;

    protected ReintegroProgramado() {
    }

    public ReintegroProgramado(Socio socio, String concepto, BigDecimal monto, LocalDate desdePeriodo) {
        this(socio, concepto, monto, desdePeriodo, RECURRENTE, false);
    }

    public ReintegroProgramado(Socio socio, String concepto, BigDecimal monto, LocalDate desdePeriodo,
                               String tipo, boolean unico) {
        this.socio = socio;
        this.concepto = concepto;
        this.monto = monto;
        this.desdePeriodo = desdePeriodo;
        this.tipo = PUNTUAL.equals(tipo) ? PUNTUAL : RECURRENTE;
        this.unico = unico;
    }

    /** Reintegro puntual: se emite una vez con la facturación del período indicado. */
    public static ReintegroProgramado puntual(Socio socio, String concepto, BigDecimal monto, LocalDate periodo) {
        return new ReintegroProgramado(socio, concepto, monto, periodo, PUNTUAL, true);
    }

    public Long getId() { return id; }
    public Socio getSocio() { return socio; }
    public String getConcepto() { return concepto; }
    public void setConcepto(String concepto) { this.concepto = concepto; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; }
    public LocalDate getDesdePeriodo() { return desdePeriodo; }
    public void setDesdePeriodo(LocalDate desdePeriodo) { this.desdePeriodo = desdePeriodo; }
    public String getTipo() { return tipo; }
    public boolean isUnico() { return unico; }
    /** Programación mensual que se repite (no un cargo pendiente de una sola vez). */
    public boolean isRecurrenteMensual() { return !unico; }
}
