package com.makerpixel.contabil.reforma.dto;

public class VersaoCalculadoraDto {
    private String versaoApp;
    private String versaoDb;
    private String dataVersaoDb;
    private String descricaoVersaoDb;
    private String statusServico; // ONLINE | OFFLINE | LOCAL_NAO_OFICIAL
    private String urlServico;

    public VersaoCalculadoraDto() {}

    public VersaoCalculadoraDto(String versaoApp, String versaoDb, String statusServico, String urlServico, String dataVersaoDb, String descricaoVersaoDb) {
        this.versaoApp = versaoApp;
        this.versaoDb = versaoDb;
        this.statusServico = statusServico;
        this.urlServico = urlServico;
        this.dataVersaoDb = dataVersaoDb;
        this.descricaoVersaoDb = descricaoVersaoDb;
    }

    public String getVersaoApp() { return versaoApp; }
    public void setVersaoApp(String versaoApp) { this.versaoApp = versaoApp; }

    public String getVersaoDb() { return versaoDb; }
    public void setVersaoDb(String versaoDb) { this.versaoDb = versaoDb; }

    public String getDataVersaoDb() { return dataVersaoDb; }
    public void setDataVersaoDb(String dataVersaoDb) { this.dataVersaoDb = dataVersaoDb; }

    public String getDescricaoVersaoDb() { return descricaoVersaoDb; }
    public void setDescricaoVersaoDb(String descricaoVersaoDb) { this.descricaoVersaoDb = descricaoVersaoDb; }

    // Compatibilidade com código prévio
    public String getVersaoMotor() { return versaoApp; }
    public void setVersaoMotor(String versaoMotor) { this.versaoApp = versaoMotor; }

    public String getVersaoRegras() { return versaoDb; }
    public void setVersaoRegras(String versaoRegras) { this.versaoDb = versaoRegras; }

    public String getStatusServico() { return statusServico; }
    public void setStatusServico(String statusServico) { this.statusServico = statusServico; }

    public String getUrlServico() { return urlServico; }
    public void setUrlServico(String urlServico) { this.urlServico = urlServico; }

    public String getDataAtualizacaoRegras() { return dataVersaoDb; }
    public void setDataAtualizacaoRegras(String dataAtualizacaoRegras) { this.dataVersaoDb = dataAtualizacaoRegras; }

    public String getObservacao() { return descricaoVersaoDb; }
    public void setObservacao(String observacao) { this.descricaoVersaoDb = observacao; }

    // Métodos estilo record para testes e services
    public String versaoMotor() { return versaoApp; }
    public String versaoRegras() { return versaoDb; }
    public String versaoDb() { return versaoDb; }
    public String versaoApp() { return versaoApp; }
    public String status() { return statusServico; }
}
