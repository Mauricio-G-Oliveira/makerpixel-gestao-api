package com.makerpixel.contabil.reforma.dto;

import java.math.BigDecimal;

/**
 * Alíquotas nominais enviadas à Calculadora RTC a partir de 2027 (proibidas antes de 2027).
 */
public class AliquotasNominaisDto {
    private BigDecimal cbs;
    private BigDecimal ibsEstadual;
    private BigDecimal ibsMunicipal;

    public AliquotasNominaisDto() {}

    public AliquotasNominaisDto(BigDecimal cbs, BigDecimal ibsEstadual, BigDecimal ibsMunicipal) {
        this.cbs = cbs;
        this.ibsEstadual = ibsEstadual;
        this.ibsMunicipal = ibsMunicipal;
    }

    public BigDecimal getCbs() { return cbs; }
    public void setCbs(BigDecimal cbs) { this.cbs = cbs; }

    public BigDecimal getIbsEstadual() { return ibsEstadual; }
    public void setIbsEstadual(BigDecimal ibsEstadual) { this.ibsEstadual = ibsEstadual; }

    public BigDecimal getIbsMunicipal() { return ibsMunicipal; }
    public void setIbsMunicipal(BigDecimal ibsMunicipal) { this.ibsMunicipal = ibsMunicipal; }
}
