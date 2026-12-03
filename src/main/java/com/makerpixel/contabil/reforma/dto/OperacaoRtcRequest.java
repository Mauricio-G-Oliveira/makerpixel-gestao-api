package com.makerpixel.contabil.reforma.dto;

import java.util.ArrayList;
import java.util.List;

public class OperacaoRtcRequest {
    private String idOperacao;
    private String dataEmissao;
    private String modeloDocumento;
    private String uf;
    private String municipio;
    private Integer tpDoc;
    private List<OperacaoItemRtcRequest> itens = new ArrayList<>();

    public OperacaoRtcRequest() {}

    public String getIdOperacao() { return idOperacao; }
    public void setIdOperacao(String idOperacao) { this.idOperacao = idOperacao; }
    public void setId(String id) { this.idOperacao = id; }

    public String getDataEmissao() { return dataEmissao; }
    public void setDataEmissao(String dataEmissao) { this.dataEmissao = dataEmissao; }
    public void setDhFatoGerador(String dhFatoGerador) { this.dataEmissao = dhFatoGerador; }

    public String getModeloDocumento() { return modeloDocumento; }
    public void setModeloDocumento(String modeloDocumento) { this.modeloDocumento = modeloDocumento; }

    public String getUf() { return uf; }
    public void setUf(String uf) { this.uf = uf; }

    public String getMunicipio() { return municipio; }
    public void setMunicipio(String municipio) { this.municipio = municipio; }

    public Integer getTpDoc() { return tpDoc; }
    public void setTpDoc(Integer tpDoc) { this.tpDoc = tpDoc; }

    public List<OperacaoItemRtcRequest> getItens() { return itens; }
    public void setItens(List<OperacaoItemRtcRequest> itens) { this.itens = itens; }
}
