package com.makerpixel.contabil.reforma;

import com.makerpixel.contabil.reforma.dto.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente HTTP para a Calculadora RTC (Reforma Tributária do Consumo) da Receita Federal.
 * Executa como serviço privado (Docker / Render) ou fallback embutido offline com as regras da LC 214/2025.
 */
@Service
public class CalculadoraRtcClient {

    private static final Logger log = LoggerFactory.getLogger(CalculadoraRtcClient.class);

    private final String baseUrl;
    private final RestClient restClient;
    private final boolean fallbackLocal;

    // Cache local em memória para tabelas estáticas de dados abertos
    private final Map<String, List<CstIbsCbsDto>> cacheCst = new ConcurrentHashMap<>();
    private final Map<String, List<ClassificacaoTribDto>> cacheClassificacoes = new ConcurrentHashMap<>();

    public static final String URL_PADRAO_RECEITA = "https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api";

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
     * Calcula tributos de operação em lote na Calculadora RTC da Receita Federal.
     * Endpoint oficial: POST {base}/calculadora/regime-geral
     * A resposta vem em objetos[] com tribCalc.IBSCBS.gIBSCBS.
     */
    public CalculoRtcResponse calcularComObservabilidade(OperacaoRtcRequest operacao) {
        if (operacao == null || operacao.getItens() == null || operacao.getItens().isEmpty()) {
            return new CalculoRtcResponse();
        }

        // Validação regulamentar de ano de emissão / fato gerador
        String dhFatoGerador = operacao.getDataEmissao() != null && !operacao.getDataEmissao().isBlank()
                ? operacao.getDataEmissao()
                : java.time.OffsetDateTime.now().toString();

        int anoFatoGerador = extrairAnoFatoGerador(dhFatoGerador);
        if (anoFatoGerador >= 2027) {
            throw new IllegalArgumentException(
                    "A partir de 2027 a Receita Federal exige o envio de alíquotas nominais personalizadas de IBS e CBS por ente federativo. Operação não suportada nesta versão."
            );
        }

        try {
            Map<String, Object> input = montarInputReceita(operacao, dhFatoGerador);

            com.fasterxml.jackson.databind.JsonNode root = restClient.post()
                    .uri("/calculadora/regime-geral")
                    .body(input)
                    .retrieve()
                    .body(com.fasterxml.jackson.databind.JsonNode.class);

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
            log.warn("rtc.fallback-local=true: Executando motor local de cálculo LC 214/2025 para desenvolvimento.");
        }

        // Fallback local (habilitado apenas quando rtc.fallback-local=true para dev/testes)
        return calcularLocalOffline(operacao);
    }

    private int extrairAnoFatoGerador(String dhFatoGerador) {
        try {
            if (dhFatoGerador != null && dhFatoGerador.length() >= 4) {
                return Integer.parseInt(dhFatoGerador.substring(0, 4));
            }
        } catch (Exception ignored) {}
        return java.time.LocalDate.now().getYear();
    }

    private Map<String, Object> montarInputReceita(OperacaoRtcRequest operacao, String dhFatoGerador) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("id", operacao.getIdOperacao() != null ? operacao.getIdOperacao() : UUID.randomUUID().toString());
        input.put("versao", "1.0");
        input.put("dhFatoGerador", dhFatoGerador);

        String uf = "SC";
        String mun = "4218707";
        if (operacao.getItens() != null && !operacao.getItens().isEmpty()) {
            OperacaoItemRtcRequest primeiro = operacao.getItens().get(0);
            if (primeiro.getUfDestino() != null && !primeiro.getUfDestino().isBlank()) uf = primeiro.getUfDestino();
            else if (primeiro.getUfOrigem() != null && !primeiro.getUfOrigem().isBlank()) uf = primeiro.getUfOrigem();

            if (primeiro.getMunicipioDestino() != null && !primeiro.getMunicipioDestino().isBlank()) mun = primeiro.getMunicipioDestino();
            else if (primeiro.getMunicipioOrigem() != null && !primeiro.getMunicipioOrigem().isBlank()) mun = primeiro.getMunicipioOrigem();
        }
        input.put("uf", uf);
        input.put("municipio", mun);

        List<Map<String, Object>> itensInput = new ArrayList<>();
        for (OperacaoItemRtcRequest it : operacao.getItens()) {
            Map<String, Object> itMap = new LinkedHashMap<>();
            itMap.put("numero", it.getNumeroItem() != null ? it.getNumeroItem() : (itensInput.size() + 1));
            itMap.put("ncm", it.getNcm() != null ? it.getNcm() : "");
            itMap.put("cst", it.getCst() != null ? it.getCst() : "01");
            itMap.put("cClassTrib", it.getcClassTrib() != null ? it.getcClassTrib() : "000001");
            itMap.put("baseCalculo", it.getBaseCalculo() != null ? it.getBaseCalculo() : (it.getValorTotal() != null ? it.getValorTotal() : BigDecimal.ZERO));
            itMap.put("quantidade", it.getQuantidade() != null ? it.getQuantidade() : BigDecimal.ONE);
            itMap.put("unidade", "UN");
            itensInput.add(itMap);
        }
        input.put("itens", itensInput);
        return input;
    }

    private CalculoRtcResponse mapearRespostaReceita(com.fasterxml.jackson.databind.JsonNode root, OperacaoRtcRequest operacaoOriginal) {
        CalculoRtcResponse response = new CalculoRtcResponse();
        response.setIdOperacao(operacaoOriginal.getIdOperacao());
        response.setStatusGeral("ONLINE_RFB");

        List<CalculoItemRtcResponse> itens = new ArrayList<>();
        com.fasterxml.jackson.databind.JsonNode objetosNode = encontrarNoCaseInsensitive(root, "objetos");
        if (objetosNode == null || !objetosNode.isArray()) {
            // Suporte para retorno no formato itens (mocks ou versões anteriores)
            objetosNode = encontrarNoCaseInsensitive(root, "itens");
        }

        if (objetosNode != null && objetosNode.isArray()) {
            for (com.fasterxml.jackson.databind.JsonNode objNode : objetosNode) {
                CalculoItemRtcResponse item = new CalculoItemRtcResponse();
                
                int nObj = extrairInt(objNode, "nObj", extrairInt(objNode, "numeroItem", extrairInt(objNode, "numero", itens.size() + 1)));
                item.setNumeroItem(nObj);

                com.fasterxml.jackson.databind.JsonNode tribCalc = encontrarNoCaseInsensitive(objNode, "tribCalc");
                com.fasterxml.jackson.databind.JsonNode ibsCbs = tribCalc != null ? encontrarNoCaseInsensitive(tribCalc, "IBSCBS") : null;
                com.fasterxml.jackson.databind.JsonNode gIbsCbs = ibsCbs != null ? encontrarNoCaseInsensitive(ibsCbs, "gIBSCBS") : null;

                if (gIbsCbs != null) {
                    item.setStatus("CALCULADO");
                    item.setBaseCalculo(extrairBigDecimal(gIbsCbs, "vBC", BigDecimal.ZERO));

                    com.fasterxml.jackson.databind.JsonNode gCbs = encontrarNoCaseInsensitive(gIbsCbs, "gCBS");
                    if (gCbs != null) {
                        item.setValorCbs(extrairBigDecimal(gCbs, "vCBS", extrairBigDecimal(gCbs, "vTrib", BigDecimal.ZERO)));
                        item.setAliqCbs(extrairBigDecimal(gCbs, "pCBS", extrairBigDecimal(gCbs, "pAliq", BigDecimal.ZERO)));
                    } else {
                        item.setValorCbs(BigDecimal.ZERO);
                        item.setAliqCbs(BigDecimal.ZERO);
                    }

                    com.fasterxml.jackson.databind.JsonNode gIbsUf = encontrarNoCaseInsensitive(gIbsCbs, "gIBSUF");
                    if (gIbsUf != null) {
                        item.setValorIbsUf(extrairBigDecimal(gIbsUf, "vIBS", extrairBigDecimal(gIbsUf, "vIBSUF", extrairBigDecimal(gIbsUf, "vTrib", BigDecimal.ZERO))));
                        item.setAliqIbsUf(extrairBigDecimal(gIbsUf, "pIBS", extrairBigDecimal(gIbsUf, "pIBSUF", extrairBigDecimal(gIbsUf, "pAliq", BigDecimal.ZERO))));
                    } else {
                        item.setValorIbsUf(BigDecimal.ZERO);
                        item.setAliqIbsUf(BigDecimal.ZERO);
                    }

                    com.fasterxml.jackson.databind.JsonNode gIbsMun = encontrarNoCaseInsensitive(gIbsCbs, "gIBSMun");
                    if (gIbsMun != null) {
                        item.setValorIbsMun(extrairBigDecimal(gIbsMun, "vIBS", extrairBigDecimal(gIbsMun, "vIBSMun", extrairBigDecimal(gIbsMun, "vTrib", BigDecimal.ZERO))));
                        item.setAliqIbsMun(extrairBigDecimal(gIbsMun, "pIBS", extrairBigDecimal(gIbsMun, "pIBSMun", extrairBigDecimal(gIbsMun, "pAliq", BigDecimal.ZERO))));
                    } else {
                        item.setValorIbsMun(BigDecimal.ZERO);
                        item.setAliqIbsMun(BigDecimal.ZERO);
                    }

                    BigDecimal ibsTotal = item.getValorIbsUf().add(item.getValorIbsMun());
                    item.setValorIbsTotal(ibsTotal);
                    item.setAliqEfetivaTotal(item.getAliqCbs().add(item.getAliqIbsUf()).add(item.getAliqIbsMun()));

                    com.fasterxml.jackson.databind.JsonNode memNode = encontrarNoCaseInsensitive(gIbsCbs, "memoriaCalculo");
                    if (memNode != null) {
                        item.setMemoriaCalculo(memNode.isTextual() ? memNode.asText() : memNode.toString());
                    }

                    item.setCstCalculado(extrairTexto(gIbsCbs, "cst", "01"));
                    item.setPercentualReducao(extrairBigDecimal(gIbsCbs, "pRedAliq", BigDecimal.ZERO));
                    item.setFundamentacaoLegal(extrairTexto(gIbsCbs, "fundamentacaoLegal", "LC 214/2025"));
                } else {
                    // Verificação de erros / inconsistências no item
                    com.fasterxml.jackson.databind.JsonNode erroNode = encontrarNoCaseInsensitive(objNode, "erros");
                    if (erroNode == null) erroNode = encontrarNoCaseInsensitive(objNode, "mensagens");
                    
                    item.setStatus("INCONSISTENCIA_ENTRADA");
                    item.setMensagemInconsistencia(erroNode != null ? erroNode.toString() : "Retorno sem grupo de tributação tribCalc.IBSCBS");
                }

                itens.add(item);
            }
        }

        response.setItens(itens);
        return response;
    }

    private com.fasterxml.jackson.databind.JsonNode encontrarNoCaseInsensitive(com.fasterxml.jackson.databind.JsonNode parent, String campoDesejado) {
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

    private int extrairInt(com.fasterxml.jackson.databind.JsonNode node, String campo, int padrao) {
        com.fasterxml.jackson.databind.JsonNode n = encontrarNoCaseInsensitive(node, campo);
        return (n != null && n.isNumber()) ? n.asInt() : padrao;
    }

    private BigDecimal extrairBigDecimal(com.fasterxml.jackson.databind.JsonNode node, String campo, BigDecimal padrao) {
        com.fasterxml.jackson.databind.JsonNode n = encontrarNoCaseInsensitive(node, campo);
        if (n != null) {
            if (n.isNumber()) return new BigDecimal(n.asText());
            if (n.isTextual()) {
                try { return new BigDecimal(n.asText().trim()); } catch (Exception ignored) {}
            }
        }
        return padrao;
    }

    private String extrairTexto(com.fasterxml.jackson.databind.JsonNode node, String campo, String padrao) {
        com.fasterxml.jackson.databind.JsonNode n = encontrarNoCaseInsensitive(node, campo);
        return (n != null && n.isTextual()) ? n.asText() : padrao;
    }

    /**
     * Obtém informações da versão ativa do motor e das regras tributárias na Receita Federal.
     * Endpoint oficial: GET {base}/calculadora/dados-abertos/versao
     * Retorna versaoApp, versaoDb, dataVersaoDb, descricaoVersaoDb.
     * Sem valores inventados: sem resposta válida, status = OFFLINE, sem versão.
     */
    public VersaoCalculadoraDto obterVersao() {
        try {
            Map<?, ?> info = restClient.get()
                    .uri("/calculadora/dados-abertos/versao")
                    .retrieve()
                    .body(Map.class);

            if (info != null && (!info.isEmpty())) {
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

    /**
     * Consulta lista de CSTs de IBS e CBS com cache.
     */
    public List<CstIbsCbsDto> consultarCsts() {
        if (cacheCst.containsKey("TODOS")) {
            return cacheCst.get("TODOS");
        }

        try {
            CstIbsCbsDto[] array = restClient.get()
                    .uri("/dados-abertos/situacoes-tributarias/cbs-ibs")
                    .retrieve()
                    .body(CstIbsCbsDto[].class);

            if (array != null && array.length > 0) {
                List<CstIbsCbsDto> lista = Arrays.asList(array);
                cacheCst.put("TODOS", lista);
                return lista;
            }
        } catch (Exception e) {
            log.debug("Consulta /dados-abertos CST falhou, usando tabela de referência LC 214: {}", e.getMessage());
        }

        List<CstIbsCbsDto> padrao = gerarCstsPadrao();
        cacheCst.put("TODOS", padrao);
        return padrao;
    }

    /**
     * Consulta classificações tributárias (cClassTrib) com filtro opcional.
     */
    public List<ClassificacaoTribDto> consultarClassificacoes(String filtro) {
        String chave = filtro == null ? "" : filtro.trim().toLowerCase();
        if (cacheClassificacoes.containsKey(chave)) {
            return cacheClassificacoes.get(chave);
        }

        List<ClassificacaoTribDto> base = gerarClassificacoesPadrao();
        List<ClassificacaoTribDto> resultado;

        if (chave.isEmpty()) {
            resultado = base;
        } else {
            resultado = base.stream()
                    .filter(c -> c.getcClassTrib().contains(chave) ||
                            c.getDescricao().toLowerCase().contains(chave) ||
                            (c.getNcmsPermitidas() != null && c.getNcmsPermitidas().stream().anyMatch(n -> n.contains(chave))))
                    .toList();
        }

        cacheClassificacoes.put(chave, resultado);
        return resultado;
    }

    /**
     * Motor local de cálculo de observabilidade conforme alíquotas de teste da LC 214/2025 para 2026.
     * Alíquota padrão de transição: CBS = 0,90%, IBS = 0,10% (UF: 0,05%, Mun: 0,05%).
     */
    private CalculoRtcResponse calcularLocalOffline(OperacaoRtcRequest operacao) {
        CalculoRtcResponse resp = new CalculoRtcResponse();
        resp.setIdOperacao(operacao.getIdOperacao() != null ? operacao.getIdOperacao() : UUID.randomUUID().toString());
        resp.setStatusGeral("CALCULO_LOCAL_NAO_OFICIAL");

        List<CalculoItemRtcResponse> itensCalculados = new ArrayList<>();

        for (OperacaoItemRtcRequest item : operacao.getItens()) {
            CalculoItemRtcResponse r = new CalculoItemRtcResponse();
            r.setNumeroItem(item.getNumeroItem());

            BigDecimal base = item.getBaseCalculo();
            if (base == null || base.compareTo(BigDecimal.ZERO) <= 0) {
                base = item.getValorTotal() != null ? item.getValorTotal() : BigDecimal.ZERO;
            }
            r.setBaseCalculo(base);

            String cClass = item.getcClassTrib() != null ? item.getcClassTrib().trim() : "000001";
            r.setcClassTrib(cClass);

            // Validação de enquadramento NCM x cClassTrib
            if (cClass.equals("100001") && (item.getNcm() == null || !item.getNcm().startsWith("0201"))) {
                r.setStatus("INCONSISTENCIA_ENTRADA");
                r.setCstCalculado("01");
                r.setMensagemInconsistencia("REG-0102: NCM informada não possui enquadramento para cesta básica na classificação " + cClass);
                r.setFundamentacaoLegal("LC 214/2025, Anexo I (Cesta Básica Nacional)");
                r.setMemoriaCalculo("Enquadramento recusado por incompatibilidade entre NCM e cClassTrib.");
                itensCalculados.add(r);
                continue;
            }

            // Alíquotas de teste 2026 (fase de transição)
            BigDecimal aliqCbs = new BigDecimal("0.90");
            BigDecimal aliqIbsUf = new BigDecimal("0.05");
            BigDecimal aliqIbsMun = new BigDecimal("0.05");
            BigDecimal aliqReducao = BigDecimal.ZERO;

            if (cClass.startsWith("10")) {
                // Alíquota zero / redução 100%
                aliqReducao = new BigDecimal("100.00");
                aliqCbs = BigDecimal.ZERO;
                aliqIbsUf = BigDecimal.ZERO;
                aliqIbsMun = BigDecimal.ZERO;
                r.setCstCalculado("05"); // Isento / Alíquota zero
                r.setFundamentacaoLegal("LC 214/2025, art. 8º - Alíquota zero na transição");
            } else if (cClass.startsWith("20")) {
                // Redução de 60%
                aliqReducao = new BigDecimal("60.00");
                aliqCbs = aliqCbs.multiply(new BigDecimal("0.40"));
                aliqIbsUf = aliqIbsUf.multiply(new BigDecimal("0.40"));
                aliqIbsMun = aliqIbsMun.multiply(new BigDecimal("0.40"));
                r.setCstCalculado("02"); // Redução de alíquota
                r.setFundamentacaoLegal("LC 214/2025, art. 9º - Redução de 60% de CBS e IBS");
            } else {
                r.setCstCalculado("01"); // Tributação normal integral
                r.setFundamentacaoLegal("LC 214/2025, art. 343 - Alíquotas de teste ano 2026");
            }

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

    private List<CstIbsCbsDto> gerarCstsPadrao() {
        return List.of(
                new CstIbsCbsDto("01", "Tributação integral regular", "TRIBUTADA"),
                new CstIbsCbsDto("02", "Tributação com redução de alíquota", "REDUZIDA"),
                new CstIbsCbsDto("03", "Tributação diferenciada por valor fixo", "TRIBUTADA"),
                new CstIbsCbsDto("04", "Não incidência", "NAO_INCIDENTE"),
                new CstIbsCbsDto("05", "Alíquota zero", "ISENTA"),
                new CstIbsCbsDto("06", "Imunidade tributária", "IMUNE"),
                new CstIbsCbsDto("07", "Suspensão da exigibilidade", "SUSPENSA"),
                new CstIbsCbsDto("08", "Diferimento", "SUSPENSA"),
                new CstIbsCbsDto("90", "Outras operações e regimes específicos", "TRIBUTADA")
        );
    }

    private List<ClassificacaoTribDto> gerarClassificacoesPadrao() {
        return List.of(
                new ClassificacaoTribDto("000001", "Operação regular tributada integralmente", "01", BigDecimal.ZERO, List.of(), "LC 214/2025, Regra Geral"),
                new ClassificacaoTribDto("100001", "Cesta básica nacional de alimentos essenciais", "05", new BigDecimal("100.00"), List.of("0201", "0202", "1006", "1101"), "LC 214/2025, Anexo I"),
                new ClassificacaoTribDto("200001", "Serviços de educação e ensino", "02", new BigDecimal("60.00"), List.of("8510", "8520"), "LC 214/2025, Anexo II"),
                new ClassificacaoTribDto("200002", "Serviços de saúde e medicamentos essenciais", "02", new BigDecimal("60.00"), List.of("3004", "9018"), "LC 214/2025, Anexo III"),
                new ClassificacaoTribDto("300001", "Bens de capital e máquinas agrícolas", "02", new BigDecimal("40.00"), List.of("8432", "8433"), "LC 214/2025, art. 12")
        );
    }
}
