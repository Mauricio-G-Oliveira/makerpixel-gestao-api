package com.makerpixel.contabil.reforma.dto;

import java.math.BigDecimal;

/**
 * Entrada de cálculo da Base de Cálculo Unificada (NF-e / NFC-e) conforme API RTC da Receita Federal.
 */
public class BaseCalculoUnificadaRequest {
    private Integer anoFatoGerador = 2026;
    private Integer tipoDocumento = 55;
    private String natureza = "bem";
    private BigDecimal vProd = BigDecimal.ZERO;
    private BigDecimal vFrete = BigDecimal.ZERO;
    private BigDecimal vSeg = BigDecimal.ZERO;
    private BigDecimal vOutro = BigDecimal.ZERO;
    private BigDecimal vDesc = BigDecimal.ZERO;
    private BigDecimal vIS = BigDecimal.ZERO;
    private BigDecimal vPIS = BigDecimal.ZERO;
    private BigDecimal vCOFINS = BigDecimal.ZERO;
    private BigDecimal vICMS = BigDecimal.ZERO;
    private BigDecimal vFCP = BigDecimal.ZERO;

    public BaseCalculoUnificadaRequest() {}

    public Integer getAnoFatoGerador() { return anoFatoGerador; }
    public void setAnoFatoGerador(Integer anoFatoGerador) { this.anoFatoGerador = anoFatoGerador; }

    public Integer getTipoDocumento() { return tipoDocumento; }
    public void setTipoDocumento(Integer tipoDocumento) { this.tipoDocumento = tipoDocumento; }

    public String getNatureza() { return natureza; }
    public void setNatureza(String natureza) { this.natureza = natureza; }

    public BigDecimal getvProd() { return vProd; }
    public void setvProd(BigDecimal vProd) { this.vProd = vProd; }

    public BigDecimal getvFrete() { return vFrete; }
    public void setvFrete(BigDecimal vFrete) { this.vFrete = vFrete; }

    public BigDecimal getvSeg() { return vSeg; }
    public void setvSeg(BigDecimal vSeg) { this.vSeg = vSeg; }

    public BigDecimal getvOutro() { return vOutro; }
    public void setvOutro(BigDecimal vOutro) { this.vOutro = vOutro; }

    public BigDecimal getvDesc() { return vDesc; }
    public void setvDesc(BigDecimal vDesc) { this.vDesc = vDesc; }

    public BigDecimal getvIS() { return vIS; }
    public void setvIS(BigDecimal vIS) { this.vIS = vIS; }

    public BigDecimal getvPIS() { return vPIS; }
    public void setvPIS(BigDecimal vPIS) { this.vPIS = vPIS; }

    public BigDecimal getvCOFINS() { return vCOFINS; }
    public void setvCOFINS(BigDecimal vCOFINS) { this.vCOFINS = vCOFINS; }

    public BigDecimal getvICMS() { return vICMS; }
    public void setvICMS(BigDecimal vICMS) { this.vICMS = vICMS; }

    public BigDecimal getvFCP() { return vFCP; }
    public void setvFCP(BigDecimal vFCP) { this.vFCP = vFCP; }
}
