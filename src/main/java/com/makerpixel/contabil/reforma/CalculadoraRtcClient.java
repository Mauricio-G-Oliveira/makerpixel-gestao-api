package com.makerpixel.contabil.reforma;

import com.fasterxml.jackson.databind.JsonNode;
import com.makerpixel.contabil.reforma.dto.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente HTTP para a Calculadora RTC (Reforma Tributária do Consumo) da Receita Federal.
 * Referência aberta (Portaria Cotec nº 342/2026):
 *   - github.com/ReceitaFederal/calculadora-rtc-regime-regular
 *   - github.com/ReceitaFederal/calculadora-rtc-simples-nacional
 */
@Service
public class CalculadoraRtcClient {

    private static final Logger log = LoggerFactory.getLogger(CalculadoraRtcClient.class);

    private final String baseUrl;
    private final RestClient restClient;
    private final boolean fallbackLocal;

    private final Map<String, List<CstIbsCbsDto>> cacheCst = new ConcurrentHashMap<>();
    private final Map<String, List<ClassificacaoTribDto>> cacheClassificacoes = new ConcurrentHashMap<>();

    public static final String URL_PADRAO_RECEITA = "https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api";

    private static final Set<String> CSTS_SEM_TRIBUTACAO = Set.of(
            "400", "410", "510", "550", "620", "800", "810", "811", "820", "830"
    );

    @Autowired
    public CalculadoraRtcClient(
            @Value("${rtc.calculadora.url:" + URL_PADRAO_RECEITA + "}") String baseUrl,
            @Value("${rtc.fallback-local:true}") boolean fallbackLocal
    ) {
        this.baseUrl = (baseUrl != null && !baseUrl.isBlank() ? baseUrl : URL_PADRAO_RECEITA).replaceAll("/+$", "");
        this.fallbackLocal = fallbackLocal;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(10).toMillis());

        this.restClient = RestClient.builder()
                .baseUrl(this.baseUrl)
                .requestFactory(factory)
                .build();
    }

    public CalculadoraRtcClient(String baseUrl) {
        this(baseUrl, true);
    }

    /**
     * Calcula tributos da operação na Calculadora RTC da Receita Federal (mapeado em CalculoRtcResponse).
     */
    public CalculoRtcResponse calcularComObservabilidade(OperacaoRtcRequest operacao) {
        if (operacao == null || operacao.getItens() == null || operacao.getItens().isEmpty()) {
            return new CalculoRtcResponse();
        }

        String dhFatoGerador = normalizarDataHoraReceita(operacao.getDataEmissao());
        int anoFatoGerador = extrairAnoFatoGerador(dhFatoGerador);
        validarAliquotasPorAno(operacao, anoFatoGerador);

        try {
            JsonNode root = enviarOperacaoReceita(operacao, dhFatoGerador, anoFatoGerador);
            if (root != null) {
                CalculoRtcResponse response = mapearRespostaReceita(root, operacao);
                if (response != null && response.getItens() != null && !response.getItens().isEmpty()) {
                    return response;
                }
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Calculadora RTC da Receita Federal ({}) indisponível: {}", baseUrl, e.getMessage());
            if (!fallbackLocal) {
                throw new CalculadoraRtcIndisponivelException(
                        "Calculadora RTC da Receita Federal (" + baseUrl + ") indisponível e rtc.fallback-local=false: " + e.getMessage(), e);
            }
            log.warn("rtc.fallback-local=true: Executando simulação local LC 214/2025 para desenvolvimento.");
        }

        return calcularLocalOffline(operacao, anoFatoGerador);
    }

    /**
     * Calcula operação devolvendo diretamente o formato ROC (objetos[].tribCalc.IBSCBS) da Receita Federal.
     */
    public Map<String, Object> calcularRoc(OperacaoRtcRequest operacao) {
        if (operacao == null || operacao.getItens() == null || operacao.getItens().isEmpty()) {
            return Map.of("objetos", List.of());
        }

        String dhFatoGerador = normalizarDataHoraReceita(operacao.getDataEmissao());
        int anoFatoGerador = extrairAnoFatoGerador(dhFatoGerador);
        validarAliquotasPorAno(operacao, anoFatoGerador);

        try {
            JsonNode root = enviarOperacaoReceita(operacao, dhFatoGerador, anoFatoGerador);
            if (root != null && root.isObject()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> rocMap = new com.fasterxml.jackson.databind.ObjectMapper().convertValue(root, Map.class);
                return rocMap;
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Calculadora RTC da Receita Federal ({}) indisponível no endpoint /calcular: {}", baseUrl, e.getMessage());
            if (!fallbackLocal) {
                throw new CalculadoraRtcIndisponivelException(
                        "Calculadora RTC da Receita Federal (" + baseUrl + ") indisponível e rtc.fallback-local=false: " + e.getMessage(), e);
            }
        }

        CalculoRtcResponse local = calcularLocalOffline(operacao, anoFatoGerador);
        return converterParaRocReceita(local);
    }

    private JsonNode enviarOperacaoReceita(OperacaoRtcRequest operacao, String dhFatoGerador, int anoFatoGerador) {
        Map<String, Object> input = montarInputReceita(operacao, dhFatoGerador, anoFatoGerador);
        try {
            return restClient.post()
                    .uri("/calculadora/regime-geral")
                    .body(input)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (HttpClientErrorException.UnprocessableEntity e422) {
            // Na especificação oficial, /observabilidade/regime-geral devolve HTTP 200 com diagnóstico por item (REG-011, etc.)
            log.debug("Receita /regime-geral retornou 422; consultando /observabilidade/regime-geral para detalhamento por item.");
            return restClient.post()
                    .uri("/calculadora/observabilidade/regime-geral")
                    .body(input)
                    .retrieve()
                    .body(JsonNode.class);
        }
    }

    private void validarAliquotasPorAno(OperacaoRtcRequest operacao, int anoFatoGerador) {
        if (anoFatoGerador < 2027) return;
        boolean todosComAliquota = operacao.getItens().stream().allMatch(it ->
                it.getAliquotasNominais() != null
                        && it.getAliquotasNominais().getCbs() != null
                        && it.getAliquotasNominais().getIbsEstadual() != null
                        && it.getAliquotasNominais().getIbsMunicipal() != null
        );
        if (!todosComAliquota) {
            throw new IllegalArgumentException(
                    "A partir de 2027 a Receita Federal exige o envio de alíquotas nominais personalizadas de IBS e CBS por ente federativo. Operação não suportada sem alíquotas nominais."
            );
        }
    }

    private String normalizarDataHoraReceita(String dataEmissao) {
        if (dataEmissao == null || dataEmissao.isBlank()) {
            return OffsetDateTime.now().withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }
        String s = dataEmissao.trim();
        if (s.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
            return s + "T12:00:00-03:00";
        }
        try {
            return OffsetDateTime.parse(s).withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (Exception ignored) {
            return s;
        }
    }

    private int extrairAnoFatoGerador(String dhFatoGerador) {
        try {
            if (dhFatoGerador != null && dhFatoGerador.length() >= 4) {
                return Integer.parseInt(dhFatoGerador.substring(0, 4));
            }
        } catch (Exception ignored) {}
        return java.time.LocalDate.now().getYear();
    }

    private int parseMunicipioIbge(String munStr) {
        if (munStr != null) {
            String dig = munStr.replaceAll("\\D", "");
            if (!dig.isEmpty()) {
                try {
                    int val = Integer.parseInt(dig);
                    if (val > 0) return val;
                } catch (NumberFormatException ignored) {}
            }
        }
        return 4218707;
    }

    private String padDigitos(String valor, int tamanho, String padrao) {
        if (valor == null) return padrao;
        String dig = valor.replaceAll("\\D", "");
        if (dig.isEmpty()) return padrao;
        if (dig.length() >= tamanho) return dig.substring(0, tamanho);
        return "0".repeat(tamanho - dig.length()) + dig;
    }

    private Map<String, Object> montarInputReceita(OperacaoRtcRequest operacao, String dhFatoGerador, int anoFatoGerador) {
        Map<String, Object> input = new LinkedHashMap<>();
        String id = operacao.getIdOperacao() != null && !operacao.getIdOperacao().isBlank()
                ? operacao.getIdOperacao()
                : UUID.randomUUID().toString();
        input.put("id", id.length() > 60 ? id.substring(0, 60) : id);
        input.put("versao", "1.0.0");
        input.put("dhFatoGerador", dhFatoGerador);

        String uf = operacao.getUf();
        String munStr = operacao.getMunicipio();
        if (operacao.getItens() != null && !operacao.getItens().isEmpty()) {
            OperacaoItemRtcRequest primeiro = operacao.getItens().get(0);
            if (uf == null || uf.isBlank()) {
                if (primeiro.getUfDestino() != null && !primeiro.getUfDestino().isBlank()) uf = primeiro.getUfDestino();
                else if (primeiro.getUfOrigem() != null && !primeiro.getUfOrigem().isBlank()) uf = primeiro.getUfOrigem();
            }
            if (munStr == null || munStr.isBlank()) {
                if (primeiro.getMunicipioDestino() != null && !primeiro.getMunicipioDestino().isBlank()) munStr = primeiro.getMunicipioDestino();
                else if (primeiro.getMunicipioOrigem() != null && !primeiro.getMunicipioOrigem().isBlank()) munStr = primeiro.getMunicipioOrigem();
            }
        }

        input.put("municipio", parseMunicipioIbge(munStr));
        input.put("uf", (uf != null && !uf.isBlank()) ? uf.trim().toUpperCase() : "SC");
        if (operacao.getTpDoc() != null) {
            input.put("tpDoc", operacao.getTpDoc());
        } else if ("55".equals(operacao.getModeloDocumento()) || "65".equals(operacao.getModeloDocumento())) {
            input.put("tpDoc", Integer.parseInt(operacao.getModeloDocumento()));
        }

        List<Map<String, Object>> itensInput = new ArrayList<>();
        for (OperacaoItemRtcRequest it : operacao.getItens()) {
            Map<String, Object> itMap = new LinkedHashMap<>();
            itMap.put("numero", it.getNumeroItem() != null ? it.getNumeroItem() : (itensInput.size() + 1));

            String ncmDig = it.getNcm() != null ? it.getNcm().replaceAll("\\D", "") : "";
            String nbsDig = it.getNbs() != null ? it.getNbs().replaceAll("\\D", "") : "";
            if (!ncmDig.isEmpty()) {
                itMap.put("ncm", ncmDig);
            } else if (!nbsDig.isEmpty()) {
                itMap.put("nbs", nbsDig);
            }

            itMap.put("cst", padDigitos(it.getCst(), 3, "000"));
            itMap.put("cClassTrib", padDigitos(it.getcClassTrib(), 6, "000001"));
            itMap.put("baseCalculo", it.getBaseCalculo() != null ? it.getBaseCalculo() : (it.getValorTotal() != null ? it.getValorTotal() : BigDecimal.ZERO));
            itMap.put("quantidade", it.getQuantidade() != null ? it.getQuantidade() : BigDecimal.ONE);
            itMap.put("unidade", (it.getUnidade() != null && !it.getUnidade().isBlank()) ? it.getUnidade() : "UN");

            if (anoFatoGerador >= 2027 && it.getAliquotasNominais() != null) {
                Map<String, Object> nomMap = new LinkedHashMap<>();
                nomMap.put("cbs", it.getAliquotasNominais().getCbs());
                nomMap.put("ibsEstadual", it.getAliquotasNominais().getIbsEstadual());
                nomMap.put("ibsMunicipal", it.getAliquotasNominais().getIbsMunicipal());
                itMap.put("aliquotasNominais", nomMap);
            }

            itensInput.add(itMap);
        }
        input.put("itens", itensInput);
        return input;
    }

    private CalculoRtcResponse mapearRespostaReceita(JsonNode root, OperacaoRtcRequest operacaoOriginal) {
        CalculoRtcResponse response = new CalculoRtcResponse();
        response.setIdOperacao(operacaoOriginal.getIdOperacao());
        response.setStatusGeral("ONLINE_RFB");

        List<CalculoItemRtcResponse> itens = new ArrayList<>();
        JsonNode objetosNode = encontrarNoCaseInsensitive(root, "objetos");
        if (objetosNode == null || !objetosNode.isArray()) {
            objetosNode = encontrarNoCaseInsensitive(root, "itens");
        }

        if (objetosNode != null && objetosNode.isArray()) {
            for (JsonNode objNode : objetosNode) {
                CalculoItemRtcResponse item = new CalculoItemRtcResponse();
                int nObj = extrairInt(objNode, "nObj", extrairInt(objNode, "numeroItem", extrairInt(objNode, "numero", itens.size() + 1)));
                item.setNumeroItem(nObj);

                String estadoItem = extrairTexto(objNode, "estadoItem", null);
                JsonNode tribCalc = encontrarNoCaseInsensitive(objNode, "tribCalc");
                JsonNode ibsCbs = tribCalc != null ? encontrarNoCaseInsensitive(tribCalc, "IBSCBS") : null;
                JsonNode gIbsCbs = ibsCbs != null ? encontrarNoCaseInsensitive(ibsCbs, "gIBSCBS") : null;

                if ("INCONSISTENCIA_ENTRADA".equalsIgnoreCase(estadoItem) || gIbsCbs == null) {
                    JsonNode erroNode = encontrarNoCaseInsensitive(objNode, "erros");
                    if (erroNode == null) erroNode = encontrarNoCaseInsensitive(objNode, "mensagens");

                    item.setStatus("INCONSISTENCIA_ENTRADA");
                    item.setCstCalculado(extrairTexto(ibsCbs, "CST", null));
                    item.setcClassTrib(extrairTexto(ibsCbs, "cClassTrib", null));
                    item.setMensagemInconsistencia(erroNode != null ? erroNode.toString() : "Retorno sem grupo de tributação tribCalc.IBSCBS");
                    itens.add(item);
                    continue;
                }

                item.setStatus("CALCULADO");
                item.setBaseCalculo(extrairBigDecimal(gIbsCbs, "vBC", BigDecimal.ZERO));

                String cstNode = extrairTexto(ibsCbs, "CST", extrairTexto(gIbsCbs, "cst", "000"));
                String classNode = extrairTexto(ibsCbs, "cClassTrib", extrairTexto(gIbsCbs, "cClassTrib", "000001"));
                item.setCstCalculado(cstNode);
                item.setcClassTrib(classNode);

                List<String> memorias = new ArrayList<>();
                BigDecimal redMax = BigDecimal.ZERO;

                JsonNode gCbs = encontrarNoCaseInsensitive(gIbsCbs, "gCBS");
                if (gCbs != null) {
                    item.setValorCbs(extrairBigDecimal(gCbs, "vCBS", extrairBigDecimal(gCbs, "vTrib", BigDecimal.ZERO)));
                    BigDecimal pNomCbs = extrairBigDecimal(gCbs, "pCBS", extrairBigDecimal(gCbs, "pAliq", BigDecimal.ZERO));
                    JsonNode gRedCbs = encontrarNoCaseInsensitive(gCbs, "gRed");
                    if (gRedCbs != null) {
                        redMax = redMax.max(extrairBigDecimal(gRedCbs, "pRedAliq", BigDecimal.ZERO));
                        item.setAliqCbs(extrairBigDecimal(gRedCbs, "pAliqEfet", pNomCbs));
                    } else {
                        item.setAliqCbs(pNomCbs);
                    }
                    String mem = extrairTexto(gCbs, "memoriaCalculo", null);
                    if (mem != null) memorias.add(mem);
                } else {
                    item.setValorCbs(BigDecimal.ZERO);
                    item.setAliqCbs(BigDecimal.ZERO);
                }

                JsonNode gIbsUf = encontrarNoCaseInsensitive(gIbsCbs, "gIBSUF");
                if (gIbsUf != null) {
                    item.setValorIbsUf(extrairBigDecimal(gIbsUf, "vIBSUF", extrairBigDecimal(gIbsUf, "vIBS", extrairBigDecimal(gIbsUf, "vTrib", BigDecimal.ZERO))));
                    BigDecimal pNomUf = extrairBigDecimal(gIbsUf, "pIBSUF", extrairBigDecimal(gIbsUf, "pIBS", extrairBigDecimal(gIbsUf, "pAliq", BigDecimal.ZERO)));
                    JsonNode gRedUf = encontrarNoCaseInsensitive(gIbsUf, "gRed");
                    if (gRedUf != null) {
                        redMax = redMax.max(extrairBigDecimal(gRedUf, "pRedAliq", BigDecimal.ZERO));
                        item.setAliqIbsUf(extrairBigDecimal(gRedUf, "pAliqEfet", pNomUf));
                    } else {
                        item.setAliqIbsUf(pNomUf);
                    }
                    String mem = extrairTexto(gIbsUf, "memoriaCalculo", null);
                    if (mem != null) memorias.add(mem);
                } else {
                    item.setValorIbsUf(BigDecimal.ZERO);
                    item.setAliqIbsUf(BigDecimal.ZERO);
                }

                JsonNode gIbsMun = encontrarNoCaseInsensitive(gIbsCbs, "gIBSMun");
                if (gIbsMun != null) {
                    item.setValorIbsMun(extrairBigDecimal(gIbsMun, "vIBSMun", extrairBigDecimal(gIbsMun, "vIBS", extrairBigDecimal(gIbsMun, "vTrib", BigDecimal.ZERO))));
                    BigDecimal pNomMun = extrairBigDecimal(gIbsMun, "pIBSMun", extrairBigDecimal(gIbsMun, "pIBS", extrairBigDecimal(gIbsMun, "pAliq", BigDecimal.ZERO)));
                    JsonNode gRedMun = encontrarNoCaseInsensitive(gIbsMun, "gRed");
                    if (gRedMun != null) {
                        redMax = redMax.max(extrairBigDecimal(gRedMun, "pRedAliq", BigDecimal.ZERO));
                        item.setAliqIbsMun(extrairBigDecimal(gRedMun, "pAliqEfet", pNomMun));
                    } else {
                        item.setAliqIbsMun(pNomMun);
                    }
                    String mem = extrairTexto(gIbsMun, "memoriaCalculo", null);
                    if (mem != null) memorias.add(mem);
                } else {
                    item.setValorIbsMun(BigDecimal.ZERO);
                    item.setAliqIbsMun(BigDecimal.ZERO);
                }

                BigDecimal vIbs = extrairBigDecimal(gIbsCbs, "vIBS", null);
                item.setValorIbsTotal(vIbs != null ? vIbs : item.getValorIbsUf().add(item.getValorIbsMun()));
                item.setAliqEfetivaTotal(item.getAliqCbs().add(item.getAliqIbsUf()).add(item.getAliqIbsMun()));

                if (redMax.compareTo(BigDecimal.ZERO) > 0) {
                    item.setPercentualReducao(redMax);
                } else {
                    item.setPercentualReducao(extrairBigDecimal(gIbsCbs, "pRedAliq", BigDecimal.ZERO));
                }

                JsonNode memNode = encontrarNoCaseInsensitive(gIbsCbs, "memoriaCalculo");
                if (memNode != null && memNode.isTextual()) {
                    memorias.add(memNode.asText());
                }
                item.setMemoriaCalculo(memorias.isEmpty() ? null : String.join(" | ", memorias));
                item.setFundamentacaoLegal(extrairTexto(gIbsCbs, "fundamentacaoLegal", "LC 214/2025"));

                itens.add(item);
            }
        }

        response.setItens(itens);
        return response;
    }

    /**
     * Base de cálculo unificada (NF-e / NFC-e) conforme /calculadora/base-calculo/base-calculo-unificada.
     */
    public BaseCalculoUnificadaResponse calcularBaseCalculoUnificada(BaseCalculoUnificadaRequest req) {
        if (req == null) return new BaseCalculoUnificadaResponse();

        try {
            BaseCalculoUnificadaResponse remota = restClient.post()
                    .uri("/calculadora/base-calculo/base-calculo-unificada")
                    .body(req)
                    .retrieve()
                    .body(BaseCalculoUnificadaResponse.class);
            if (remota != null) return remota;
        } catch (Exception e) {
            log.debug("Endpoint /base-calculo-unificada remoto indisponível: {}", e.getMessage());
            if (!fallbackLocal) {
                throw new CalculadoraRtcIndisponivelException(
                        "Endpoint /base-calculo-unificada indisponível e rtc.fallback-local=false: " + e.getMessage(), e);
            }
        }

        int ano = req.getAnoFatoGerador() != null ? req.getAnoFatoGerador() : 2026;
        BigDecimal bruto = nvl(req.getvProd()).add(nvl(req.getvFrete())).add(nvl(req.getvSeg()))
                .add(nvl(req.getvOutro())).subtract(nvl(req.getvDesc()));
        BigDecimal icmsFcp = nvl(req.getvICMS()).add(nvl(req.getvFCP()));
        BigDecimal vIs = nvl(req.getvIS());
        BigDecimal pis = nvl(req.getvPIS());
        BigDecimal cofins = nvl(req.getvCOFINS());

        List<String> avisos = new ArrayList<>();
        BigDecimal deducaoPisCofins = BigDecimal.ZERO;
        if (ano == 2026) {
            deducaoPisCofins = pis.add(cofins);
        } else if (ano >= 2027) {
            if (pis.compareTo(BigDecimal.ZERO) > 0) {
                avisos.add("Campo vPIS não compõe as bases para o ano " + ano + " (vigência 2026–2026) e foi ignorado no cálculo");
            }
            if (cofins.compareTo(BigDecimal.ZERO) > 0) {
                avisos.add("Campo vCOFINS não compõe as bases para o ano " + ano + " (vigência 2026–2026) e foi ignorado no cálculo");
            }
        }

        BigDecimal baseRG = bruto.add(vIs).subtract(icmsFcp).subtract(deducaoPisCofins).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal baseIS = bruto.subtract(icmsFcp).subtract(deducaoPisCofins).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal baseSN = bruto.add(vIs).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        return new BaseCalculoUnificadaResponse(baseRG, baseIS, baseSN, avisos);
    }

    private BigDecimal nvl(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    private JsonNode encontrarNoCaseInsensitive(JsonNode parent, String campoDesejado) {
        if (parent == null || !parent.isObject()) return null;
        if (parent.has(campoDesejado)) return parent.get(campoDesejado);
        var it = parent.fieldNames();
        while (it.hasNext()) {
            String nome = it.next();
            if (nome.equalsIgnoreCase(campoDesejado)) {
                return parent.get(nome);
            }
        }
        return null;
    }

    private int extrairInt(JsonNode node, String campo, int padrao) {
        JsonNode n = encontrarNoCaseInsensitive(node, campo);
        return (n != null && n.isNumber()) ? n.asInt() : padrao;
    }

    private BigDecimal extrairBigDecimal(JsonNode node, String campo, BigDecimal padrao) {
        JsonNode n = encontrarNoCaseInsensitive(node, campo);
        if (n != null) {
            if (n.isNumber()) return new BigDecimal(n.asText());
            if (n.isTextual()) {
                try { return new BigDecimal(n.asText().trim()); } catch (Exception ignored) {}
            }
        }
        return padrao;
    }

    private String extrairTexto(JsonNode node, String campo, String padrao) {
        JsonNode n = encontrarNoCaseInsensitive(node, campo);
        return (n != null && n.isTextual()) ? n.asText() : padrao;
    }

    /**
     * Consulta versão ativa da Calculadora RTC da Receita Federal (/calculadora/dados-abertos/versao).
     */
    public VersaoCalculadoraDto obterVersao() {
        try {
            Map<?, ?> info = restClient.get()
                    .uri("/calculadora/dados-abertos/versao")
                    .retrieve()
                    .body(Map.class);

            if (info != null && !info.isEmpty()) {
                String versaoApp = extrairStringMap(info, "versaoApp");
                String versaoDb = extrairStringMap(info, "versaoDb");
                String dataVersaoDb = extrairStringMap(info, "dataVersaoDb");
                String descricaoVersaoDb = extrairStringMap(info, "descricaoVersaoDb");

                if (versaoApp != null || versaoDb != null) {
                    return new VersaoCalculadoraDto(
                            versaoApp,
                            versaoDb,
                            "ONLINE",
                            baseUrl,
                            dataVersaoDb,
                            descricaoVersaoDb != null ? descricaoVersaoDb : "Calculadora RTC da Receita Federal conectada"
                    );
                }
            }
        } catch (Exception e) {
            log.debug("Consulta /calculadora/dados-abertos/versao na calculadora remota falhou: {}", e.getMessage());
        }

        if (!fallbackLocal) {
            return new VersaoCalculadoraDto(null, null, "OFFLINE", baseUrl, null, "Calculadora RTC da Receita Federal indisponível");
        }

        return new VersaoCalculadoraDto("LOCAL-DEV", "LOCAL-LC214", "LOCAL_NAO_OFICIAL", baseUrl, null, "Motor offline embutido para ambiente de desenvolvimento");
    }

    private String extrairStringMap(Map<?, ?> map, String chave) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (String.valueOf(e.getKey()).equalsIgnoreCase(chave) && e.getValue() != null) {
                return String.valueOf(e.getValue());
            }
        }
        return null;
    }

    public List<CstIbsCbsDto> consultarCsts() {
        if (cacheCst.containsKey("TODOS")) {
            return cacheCst.get("TODOS");
        }

        try {
            CstIbsCbsDto[] array = restClient.get()
                    .uri("/calculadora/dados-abertos/situacoes-tributarias/cbs-ibs")
                    .retrieve()
                    .body(CstIbsCbsDto[].class);

            if (array != null && array.length > 0) {
                List<CstIbsCbsDto> lista = Arrays.asList(array);
                cacheCst.put("TODOS", lista);
                return lista;
            }
        } catch (Exception e) {
            log.debug("Consulta /dados-abertos CST falhou, usando tabela SVRS de referência LC 214: {}", e.getMessage());
        }

        List<CstIbsCbsDto> padrao = gerarCstsPadrao();
        cacheCst.put("TODOS", padrao);
        return padrao;
    }

    public List<ClassificacaoTribDto> consultarClassificacoes(String filtro) {
        String chave = filtro == null ? "" : filtro.trim().toLowerCase();
        if (cacheClassificacoes.containsKey(chave)) {
            return cacheClassificacoes.get(chave);
        }

        List<ClassificacaoTribDto> base = gerarClassificacoesPadrao();
        List<ClassificacaoTribDto> resultado = chave.isEmpty()
                ? base
                : base.stream()
                    .filter(c -> c.getcClassTrib().contains(chave)
                            || c.getDescricao().toLowerCase().contains(chave)
                            || (c.getNcmsPermitidas() != null && c.getNcmsPermitidas().stream().anyMatch(n -> n.contains(chave))))
                    .toList();

        cacheClassificacoes.put(chave, resultado);
        return resultado;
    }

    private CalculoRtcResponse calcularLocalOffline(OperacaoRtcRequest operacao, int anoFatoGerador) {
        CalculoRtcResponse resp = new CalculoRtcResponse();
        resp.setIdOperacao(operacao.getIdOperacao() != null ? operacao.getIdOperacao() : UUID.randomUUID().toString());
        resp.setStatusGeral("CALCULO_LOCAL_NAO_OFICIAL");

        List<CalculoItemRtcResponse> itensCalculados = new ArrayList<>();

        for (OperacaoItemRtcRequest item : operacao.getItens()) {
            CalculoItemRtcResponse r = new CalculoItemRtcResponse();
            r.setNumeroItem(item.getNumeroItem() != null ? item.getNumeroItem() : (itensCalculados.size() + 1));

            BigDecimal base = item.getBaseCalculo();
            if (base == null || base.compareTo(BigDecimal.ZERO) <= 0) {
                base = item.getValorTotal() != null ? item.getValorTotal() : BigDecimal.ZERO;
            }
            r.setBaseCalculo(base);

            String cstInformado = item.getCst() != null && !item.getCst().isBlank() ? padDigitos(item.getCst(), 3, "000") : null;
            String cClass = padDigitos(item.getcClassTrib(), 6, "000001");
            r.setcClassTrib(cClass);

            // Validação de consistência CST × cClassTrib (3 primeiros dígitos do cClassTrib = CST)
            if (cstInformado != null && !cClass.startsWith(cstInformado)) {
                r.setStatus("INCONSISTENCIA_ENTRADA");
                r.setCstCalculado(cstInformado);
                r.setMensagemInconsistencia("REG-CST: cClassTrib " + cClass + " não pertence ao CST " + cstInformado + ".");
                r.setFundamentacaoLegal("LC 214/2025 / Tabela Conformidade Fácil (SVRS)");
                r.setMemoriaCalculo("Enquadramento recusado por incompatibilidade entre CST e cClassTrib.");
                itensCalculados.add(r);
                continue;
            }

            String cstEsperado = cstInformado != null ? cstInformado : cClass.substring(0, 3);
            r.setCstCalculado(cstEsperado);

            if (CSTS_SEM_TRIBUTACAO.contains(cstEsperado)) {
                r.setStatus("CALCULADO");
                r.setAliqCbs(BigDecimal.ZERO);
                r.setValorCbs(BigDecimal.ZERO);
                r.setAliqIbsUf(BigDecimal.ZERO);
                r.setValorIbsUf(BigDecimal.ZERO);
                r.setAliqIbsMun(BigDecimal.ZERO);
                r.setValorIbsMun(BigDecimal.ZERO);
                r.setValorIbsTotal(BigDecimal.ZERO);
                r.setPercentualReducao(BigDecimal.ZERO);
                r.setAliqEfetivaTotal(BigDecimal.ZERO);
                r.setFundamentacaoLegal("LC 214/2025 - CST " + cstEsperado + " sem tributação");
                r.setMemoriaCalculo("Sem tributação IBS/CBS para CST " + cstEsperado + ".");
                itensCalculados.add(r);
                continue;
            }

            // Alíquotas nominais: personalizadas em 2027+, ou transição LC 214/2025 em 2026
            BigDecimal aliqNomCbs = (anoFatoGerador >= 2027 && item.getAliquotasNominais() != null)
                    ? item.getAliquotasNominais().getCbs()
                    : new BigDecimal("0.90");
            BigDecimal aliqNomIbsUf = (anoFatoGerador >= 2027 && item.getAliquotasNominais() != null)
                    ? item.getAliquotasNominais().getIbsEstadual()
                    : new BigDecimal("0.05");
            BigDecimal aliqNomIbsMun = (anoFatoGerador >= 2027 && item.getAliquotasNominais() != null)
                    ? item.getAliquotasNominais().getIbsMunicipal()
                    : new BigDecimal("0.05");

            BigDecimal aliqReducao = BigDecimal.ZERO;
            if ("200003".equals(cClass) || "200014".equals(cClass) || "100001".equals(cClass)) {
                aliqReducao = new BigDecimal("100.00");
                r.setFundamentacaoLegal("LC 214/2025, Anexo I/XV - Alíquota zero (redução de 100%)");
            } else if ("200".equals(cstEsperado) || "011".equals(cstEsperado) || "515".equals(cstEsperado)) {
                aliqReducao = new BigDecimal("60.00");
                r.setFundamentacaoLegal("LC 214/2025 - Redução de 60% de CBS e IBS");
            } else {
                r.setFundamentacaoLegal("LC 214/2025, Art. 343 - Alíquotas de referência na transição");
            }

            BigDecimal fator = BigDecimal.ONE.subtract(aliqReducao.divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP));
            BigDecimal aliqCbs = aliqNomCbs.multiply(fator).setScale(4, RoundingMode.HALF_UP);
            BigDecimal aliqIbsUf = aliqNomIbsUf.multiply(fator).setScale(4, RoundingMode.HALF_UP);
            BigDecimal aliqIbsMun = aliqNomIbsMun.multiply(fator).setScale(4, RoundingMode.HALF_UP);

            BigDecimal valCbs = base.multiply(aliqCbs).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            BigDecimal valIbsUf = base.multiply(aliqIbsUf).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            BigDecimal valIbsMun = base.multiply(aliqIbsMun).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            BigDecimal valIbsTotal = valIbsUf.add(valIbsMun);

            r.setStatus("CALCULADO");
            r.setAliqCbs(aliqCbs);
            r.setValorCbs(valCbs);
            r.setAliqIbsUf(aliqIbsUf);
            r.setValorIbsUf(valIbsUf);
            r.setAliqIbsMun(aliqIbsMun);
            r.setValorIbsMun(valIbsMun);
            r.setValorIbsTotal(valIbsTotal);
            r.setPercentualReducao(aliqReducao);
            r.setAliqEfetivaTotal(aliqCbs.add(aliqIbsUf).add(aliqIbsMun));

            r.setMemoriaCalculo(String.format(Locale.US,
                    "Base: R$ %.2f | CBS: %.2f%% = R$ %.2f | IBS UF: %.2f%% = R$ %.2f | IBS Mun: %.2f%% = R$ %.2f | Total IBS+CBS: R$ %.2f",
                    base, aliqCbs, valCbs, aliqIbsUf, valIbsUf, aliqIbsMun, valIbsMun, valCbs.add(valIbsTotal)));

            itensCalculados.add(r);
        }

        resp.setItens(itensCalculados);
        return resp;
    }

    private Map<String, Object> converterParaRocReceita(CalculoRtcResponse resp) {
        List<Map<String, Object>> objetos = new ArrayList<>();
        for (CalculoItemRtcResponse it : resp.getItens()) {
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("nObj", it.getNumeroItem());
            if ("INCONSISTENCIA_ENTRADA".equals(it.getStatus())) {
                obj.put("estadoItem", "INCONSISTENCIA_ENTRADA");
                obj.put("erros", List.of(Map.of(
                        "code", "REG-CST",
                        "title", "Inconsistência tributária",
                        "detail", it.getMensagemInconsistencia() != null ? it.getMensagemInconsistencia() : "Item inválido"
                )));
                objetos.add(obj);
                continue;
            }

            obj.put("estadoItem", "CALCULO_SIMULADO");
            obj.put("calculoSimulado", true);

            Map<String, Object> gCbs = new LinkedHashMap<>();
            gCbs.put("pCBS", it.getAliqCbs());
            gCbs.put("vCBS", it.getValorCbs());
            if (it.getPercentualReducao() != null && it.getPercentualReducao().compareTo(BigDecimal.ZERO) > 0) {
                gCbs.put("gRed", Map.of("pRedAliq", it.getPercentualReducao(), "pAliqEfet", it.getAliqCbs()));
            }
            if (it.getMemoriaCalculo() != null) gCbs.put("memoriaCalculo", it.getMemoriaCalculo());

            Map<String, Object> gIbsUf = new LinkedHashMap<>();
            gIbsUf.put("pIBSUF", it.getAliqIbsUf());
            gIbsUf.put("vIBSUF", it.getValorIbsUf());
            if (it.getPercentualReducao() != null && it.getPercentualReducao().compareTo(BigDecimal.ZERO) > 0) {
                gIbsUf.put("gRed", Map.of("pRedAliq", it.getPercentualReducao(), "pAliqEfet", it.getAliqIbsUf()));
            }

            Map<String, Object> gIbsMun = new LinkedHashMap<>();
            gIbsMun.put("pIBSMun", it.getAliqIbsMun());
            gIbsMun.put("vIBSMun", it.getValorIbsMun());
            if (it.getPercentualReducao() != null && it.getPercentualReducao().compareTo(BigDecimal.ZERO) > 0) {
                gIbsMun.put("gRed", Map.of("pRedAliq", it.getPercentualReducao(), "pAliqEfet", it.getAliqIbsMun()));
            }

            Map<String, Object> gIbsCbs = new LinkedHashMap<>();
            gIbsCbs.put("vBC", it.getBaseCalculo());
            gIbsCbs.put("gIBSUF", gIbsUf);
            gIbsCbs.put("gIBSMun", gIbsMun);
            gIbsCbs.put("vIBS", it.getValorIbsTotal());
            gIbsCbs.put("gCBS", gCbs);

            Map<String, Object> ibsCbs = new LinkedHashMap<>();
            ibsCbs.put("CST", it.getCstCalculado());
            ibsCbs.put("cClassTrib", it.getcClassTrib());
            ibsCbs.put("gIBSCBS", gIbsCbs);

            obj.put("tribCalc", Map.of("IBSCBS", ibsCbs));
            objetos.add(obj);
        }
        return Map.of("objetos", objetos, "statusGeral", resp.getStatusGeral());
    }

    private List<CstIbsCbsDto> gerarCstsPadrao() {
        return List.of(
                new CstIbsCbsDto("000", "Tributação integral", "TRIBUTADA"),
                new CstIbsCbsDto("010", "Tributação com alíquotas uniformes", "TRIBUTADA"),
                new CstIbsCbsDto("011", "Tributação com alíquotas uniformes reduzidas", "REDUZIDA"),
                new CstIbsCbsDto("200", "Alíquota reduzida", "REDUZIDA"),
                new CstIbsCbsDto("220", "Alíquota fixa", "TRIBUTADA"),
                new CstIbsCbsDto("221", "Alíquota fixa proporcional", "TRIBUTADA"),
                new CstIbsCbsDto("222", "Redução de base de cálculo", "REDUZIDA"),
                new CstIbsCbsDto("400", "Isenção", "ISENTA"),
                new CstIbsCbsDto("410", "Imunidade e não incidência", "IMUNE"),
                new CstIbsCbsDto("510", "Diferimento", "SUSPENSA"),
                new CstIbsCbsDto("515", "Diferimento com redução de alíquota", "REDUZIDA"),
                new CstIbsCbsDto("550", "Suspensão", "SUSPENSA"),
                new CstIbsCbsDto("620", "Tributação monofásica", "TRIBUTADA"),
                new CstIbsCbsDto("800", "Transferência de crédito", "NAO_INCIDENTE"),
                new CstIbsCbsDto("810", "Ajuste de IBS na ZFM", "NAO_INCIDENTE"),
                new CstIbsCbsDto("811", "Ajustes", "NAO_INCIDENTE"),
                new CstIbsCbsDto("820", "Tributação em documento específico", "NAO_INCIDENTE"),
                new CstIbsCbsDto("830", "Exclusão da base de cálculo", "NAO_INCIDENTE")
        );
    }

    private List<ClassificacaoTribDto> gerarClassificacoesPadrao() {
        return List.of(
                new ClassificacaoTribDto("000001", "Situações tributadas integralmente pelo IBS e CBS", "000", BigDecimal.ZERO, List.of(), "LC 214/2025, Regra Geral"),
                new ClassificacaoTribDto("200003", "Cesta básica nacional de alimentos (alíquota zero)", "200", new BigDecimal("100.00"), List.of("0201", "0202", "0401", "1006", "1101"), "LC 214/2025, Anexo I"),
                new ClassificacaoTribDto("200014", "Produtos hortícolas, frutas e ovos", "200", new BigDecimal("100.00"), List.of("0407", "0701", "0803"), "LC 214/2025, Anexo XV"),
                new ClassificacaoTribDto("200028", "Serviços de educação", "200", new BigDecimal("60.00"), List.of(), "LC 214/2025, Anexo II"),
                new ClassificacaoTribDto("200029", "Serviços de saúde humana", "200", new BigDecimal("60.00"), List.of(), "LC 214/2025, Anexo III"),
                new ClassificacaoTribDto("200032", "Medicamentos destinados ao consumo humano", "200", new BigDecimal("60.00"), List.of("3003", "3004"), "LC 214/2025, Art. 133"),
                new ClassificacaoTribDto("200035", "Produtos de higiene pessoal e limpeza", "200", new BigDecimal("60.00"), List.of("3401"), "LC 214/2025, Anexo VIII"),
                new ClassificacaoTribDto("200038", "Insumos agropecuários e aquícolas", "200", new BigDecimal("60.00"), List.of("3101", "3808"), "LC 214/2025, Anexo IX")
        );
    }
}
