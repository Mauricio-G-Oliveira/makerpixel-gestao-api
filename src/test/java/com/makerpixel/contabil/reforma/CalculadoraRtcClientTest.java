package com.makerpixel.contabil.reforma;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.makerpixel.contabil.reforma.dto.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class CalculadoraRtcClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private CalculadoraRtcClient criarClienteComMockServer(MockRestServiceServer[] serverHolder, boolean fallbackLocal) throws Exception {
        String baseUrl = "https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api";
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        serverHolder[0] = server;

        CalculadoraRtcClient client = new CalculadoraRtcClient(baseUrl, fallbackLocal);
        
        // Injetar RestClient mockado via reflection
        Field restClientField = CalculadoraRtcClient.class.getDeclaredField("restClient");
        restClientField.setAccessible(true);
        restClientField.set(client, builder.build());

        return client;
    }

    @Test
    @DisplayName("Fase 2: Versão lida com sucesso do endpoint oficial /calculadora/dados-abertos/versao")
    void testObterVersaoOficialSucesso() throws Exception {
        MockRestServiceServer[] serverHolder = new MockRestServiceServer[1];
        CalculadoraRtcClient client = criarClienteComMockServer(serverHolder, false);

        String jsonVersao = """
                {
                  "versaoApp": "v2.1.0-rfb",
                  "versaoDb": "2026.04",
                  "dataVersaoDb": "2026-04-01",
                  "descricaoVersaoDb": "Tabela de mercadorias da LC 214/2025"
                }
                """;

        serverHolder[0].expect(requestTo("https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api/calculadora/dados-abertos/versao"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(jsonVersao, MediaType.APPLICATION_JSON));

        VersaoCalculadoraDto versao = client.obterVersao();

        assertNotNull(versao);
        assertEquals("ONLINE", versao.getStatusServico());
        assertEquals("v2.1.0-rfb", versao.getVersaoApp());
        assertEquals("2026.04", versao.getVersaoDb());
        assertEquals("2026-04-01", versao.getDataVersaoDb());
        assertEquals("Tabela de mercadorias da LC 214/2025", versao.getDescricaoVersaoDb());
        serverHolder[0].verify();
    }

    @Test
    @DisplayName("Fase 2: Sem resposta do servidor oficial e fallbackLocal=false -> Status OFFLINE sem versões inventadas")
    void testObterVersaoOficialFalhaSemValoresInventados() {
        // Aponta para porta inexistente com fallbackLocal = false
        CalculadoraRtcClient client = new CalculadoraRtcClient("http://127.0.0.1:59999", false);

        VersaoCalculadoraDto versao = client.obterVersao();

        assertNotNull(versao);
        assertEquals("OFFLINE", versao.getStatusServico());
        assertNull(versao.getVersaoApp());
        assertNull(versao.getVersaoDb());
        assertNull(versao.getDataVersaoDb());
    }

    @Test
    @DisplayName("Fase 2: Resposta com objetos[] mapeada corretamente a partir do endpoint /calculadora/regime-geral")
    void testCalcularComObservabilidadeRespostaObjetosMapeada() throws Exception {
        MockRestServiceServer[] serverHolder = new MockRestServiceServer[1];
        CalculadoraRtcClient client = criarClienteComMockServer(serverHolder, false);

        String jsonResposta = """
                {
                  "id": "OP-123",
                  "objetos": [
                    {
                      "nObj": 1,
                      "estadoItem": "CALCULADO",
                      "tribCalc": {
                        "IBSCBS": {
                          "CST": "200",
                          "cClassTrib": "200028",
                          "gIBSCBS": {
                            "vBC": "1000.00",
                            "gCBS": {
                              "pCBS": "0.90",
                              "gRed": { "pRedAliq": "60.00", "pAliqEfet": "0.36" },
                              "vCBS": "3.60",
                              "memoriaCalculo": "CBS: Base 1000.00 x 0.36% = 3.60"
                            },
                            "gIBSUF": {
                              "pIBSUF": "0.05",
                              "gRed": { "pRedAliq": "60.00", "pAliqEfet": "0.02" },
                              "vIBSUF": "0.20"
                            },
                            "gIBSMun": {
                              "pIBSMun": "0.05",
                              "gRed": { "pRedAliq": "60.00", "pAliqEfet": "0.02" },
                              "vIBSMun": "0.20"
                            },
                            "vIBS": "0.40"
                          }
                        }
                      }
                    }
                  ]
                }
                """;

        serverHolder[0].expect(requestTo("https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api/calculadora/regime-geral"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.id").value("OP-123"))
                .andExpect(jsonPath("$.municipio").value(4218707))
                .andExpect(jsonPath("$.dhFatoGerador").exists())
                .andExpect(jsonPath("$.itens[0].numero").value(1))
                .andExpect(jsonPath("$.itens[0].ncm").value("84713012"))
                .andExpect(jsonPath("$.itens[0].cst").value("200"))
                .andRespond(withSuccess(jsonResposta, MediaType.APPLICATION_JSON));

        OperacaoRtcRequest req = new OperacaoRtcRequest();
        req.setIdOperacao("OP-123");
        req.setDataEmissao("2026-11-20T10:00:00-03:00");

        OperacaoItemRtcRequest item = new OperacaoItemRtcRequest();
        item.setNumeroItem(1);
        item.setNcm("84713012");
        item.setCst("200");
        item.setcClassTrib("200028");
        item.setBaseCalculo(new BigDecimal("1000.00"));
        item.setQuantidade(BigDecimal.ONE);
        req.setItens(List.of(item));

        CalculoRtcResponse resp = client.calcularComObservabilidade(req);

        assertNotNull(resp);
        assertEquals("ONLINE_RFB", resp.getStatusGeral());
        assertEquals(1, resp.getItens().size());

        CalculoItemRtcResponse ci = resp.getItens().get(0);
        assertEquals(1, ci.getNumeroItem());
        assertEquals("CALCULADO", ci.getStatus());
        assertEquals("200", ci.getCstCalculado());
        assertEquals("200028", ci.getcClassTrib());
        assertEquals(new BigDecimal("60.00"), ci.getPercentualReducao());
        assertEquals(new BigDecimal("1000.00"), ci.getBaseCalculo());
        assertEquals(new BigDecimal("3.60"), ci.getValorCbs());
        assertEquals(new BigDecimal("0.20"), ci.getValorIbsUf());
        assertEquals(new BigDecimal("0.20"), ci.getValorIbsMun());
        assertEquals(new BigDecimal("0.40"), ci.getValorIbsTotal());
        assertTrue(ci.getMemoriaCalculo().contains("1000.00"));
        serverHolder[0].verify();
    }

    @Test
    @DisplayName("Fase 2: Receita Federal fora do ar com fallbackLocal=false lança CalculadoraRtcIndisponivelException")
    void testReceitaForaDoArComFallbackFalseLancaExcecao() {
        CalculadoraRtcClient client = new CalculadoraRtcClient("http://127.0.0.1:59999", false);

        OperacaoRtcRequest req = new OperacaoRtcRequest();
        req.setIdOperacao("OP-FAIL");
        req.setDataEmissao("2026-10-10T10:00:00-03:00");
        OperacaoItemRtcRequest it = new OperacaoItemRtcRequest();
        it.setNumeroItem(1);
        it.setBaseCalculo(new BigDecimal("100.00"));
        req.setItens(List.of(it));

        assertThrows(CalculadoraRtcIndisponivelException.class, () -> {
            client.calcularComObservabilidade(req);
        });
    }

    @Test
    @DisplayName("Fase 2: Operação a partir de 2027 sem alíquotas nominais é recusada com mensagem clara")
    void testOperacao2027RecusadaComMensagemClara() {
        CalculadoraRtcClient client = new CalculadoraRtcClient("https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api", false);

        OperacaoRtcRequest req = new OperacaoRtcRequest();
        req.setIdOperacao("OP-2027");
        req.setDataEmissao("2027-01-05T10:00:00-03:00");
        OperacaoItemRtcRequest it = new OperacaoItemRtcRequest();
        it.setNumeroItem(1);
        it.setBaseCalculo(new BigDecimal("100.00"));
        req.setItens(List.of(it));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> {
            client.calcularComObservabilidade(req);
        });

        assertTrue(ex.getMessage().contains("2027"));
        assertTrue(ex.getMessage().contains("alíquotas nominais"));
    }

    @Test
    @DisplayName("Base de Cálculo Unificada 2027 ignora PIS/COFINS e preserva avisos conforme Receita Federal")
    void testBaseCalculoUnificadaLocal2027() {
        CalculadoraRtcClient client = new CalculadoraRtcClient("http://127.0.0.1:59999", true);
        BaseCalculoUnificadaRequest req = new BaseCalculoUnificadaRequest();
        req.setAnoFatoGerador(2027);
        req.setvProd(new BigDecimal("1000.00"));
        req.setvFrete(new BigDecimal("50.00"));
        req.setvSeg(new BigDecimal("20.00"));
        req.setvOutro(new BigDecimal("10.00"));
        req.setvDesc(new BigDecimal("50.00"));
        req.setvIS(new BigDecimal("30.00"));
        req.setvPIS(new BigDecimal("9.25"));
        req.setvCOFINS(new BigDecimal("46.25"));
        req.setvICMS(new BigDecimal("180.00"));
        req.setvFCP(new BigDecimal("10.00"));

        BaseCalculoUnificadaResponse resp = client.calcularBaseCalculoUnificada(req);
        assertEquals(new BigDecimal("870.00"), resp.getBaseRG());
        assertEquals(new BigDecimal("840.00"), resp.getBaseIS());
        assertEquals(new BigDecimal("1060.00"), resp.getBaseSN());
        assertEquals(2, resp.getAvisos().size());
    }
}
