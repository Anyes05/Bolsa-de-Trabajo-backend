package uy.ccisj.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

// API de la Bolsa de Trabajo de la CCISJ: socios, postulantes, ofertas, caja y comunicados.
@SpringBootApplication
@EnableScheduling
public class CcisjApplication {
    public static void main(String[] args) {
        SpringApplication.run(CcisjApplication.class, args);
    }
}