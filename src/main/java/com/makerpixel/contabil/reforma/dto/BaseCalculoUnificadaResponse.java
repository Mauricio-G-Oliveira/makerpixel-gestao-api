package com.makerpixel.contabil.reforma.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Resposta da Base de Cálculo Unificada (Regime Geral, Imposto Seletivo e Simples Nacional).
 */
public class BaseCalculoUnificadaResponse {
    private BigDecimal baseRG = BigDecimal.ZERO;
    private BigDecimal baseIS = BigDecimal.ZERO;
    private BigDecimal baseSN = BigDecimal.ZERO;
    private List<String> avisos = new ArrayList<>();

    public BaseCalculoUnificadaResponse() {}

    public BaseCalculoUnificadaResponse(BigDecimal baseRG, BigDecimal baseIS, BigDecimal baseSN, List<String> avisos) {
        this.baseRG = baseRG;
        this.baseIS = baseIS;
        this.baseSN = baseSN;
        this.avisos = avisos != null ? avisos : new ArrayList<>();
    }

    public BigDecimal getBaseRG() { return baseRG; }
    public void setBaseRG(BigDecimal baseRG) { this.baseRG = baseRG; }

    public BigDecimal getBaseIS() { return baseIS; }
    public void setBaseIS(BigDecimal baseIS) { this.baseIS = baseIS; }

    public BigDecimal getBaseSN() { return baseSN; }
    public void setBaseSN(BigDecimal baseSN) { this.baseSN = baseSN; }

    public List<String> getAvisos() { return avisos; }
    public void setAvisos(List<String> avisos) { this.avisos = avisos; }
}
