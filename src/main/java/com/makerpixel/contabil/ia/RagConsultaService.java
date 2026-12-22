package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orquestrador RAG da Etapa 1 (custo zero):
 * valida cota atômica por escritório antes de buscar, aplica cache por pergunta repetida,
 * devolve trechos com [Fonte · Referência] ou recusa honestamente sugerindo Suporte / Calculadora RTC.
 */
@Service
public class RagConsultaService {

    private static final ZoneId ZONE_BR = ZoneId.of("America/Sao_Paulo");
    private static final String MENSAGEM_SEM_BASE =
        "Não encontrei orientação verificada na base oficial cadastrada para essa dúvida. " +
        "Para evitar informações incorretas, acione o Suporte MakerPixel. " +
        "Em dúvidas de cálculo de IBS/CBS, utilize exclusivamente a Calculadora RTC oficial do sistema.";

    private record EntradaCache(PerguntaIaResponse resposta, Instant expiraEm) {}

    private final BuscaConhecimentoService buscaService;
    private final ConhecimentoBuscaPort port;
    private final GeradorResposta geradorResposta;
    private final long cacheTtlMinutos;
    private final Map<String, EntradaCache> cache = new ConcurrentHashMap<>();

    public RagConsultaService(
        BuscaConhecimentoService buscaService,
        ConhecimentoBuscaPort port,
        GeradorResposta geradorResposta,
        @Value("${ia.cache-ttl-minutos:60}") long cacheTtlMinutos
    ) {
        this.buscaService = buscaService;
        this.port = port;
        this.geradorResposta = geradorResposta;
        this.cacheTtlMinutos = Math.max(1, cacheTtlMinutos);
    }

    public CotaIaResponse obterCota(UUID escritorioId, boolean adminProduto) {
        if (adminProduto && escritorioId == null) {
            return new CotaIaResponse(0, 1500);
        }
        String anoMes = YearMonth.now(ZONE_BR).toString();
        int limite = port.obterLimiteMensalPlano(escritorioId);
        int usadas = port.obterPerguntasRealizadasMes(escritorioId, anoMes);
        return new CotaIaResponse(usadas, limite);
    }

    public PerguntaIaResponse perguntar(
        UUID escritorioId,
        boolean adminProduto,
        PerguntaIaRequest request
    ) {
        if (request == null || request.pergunta() == null || request.pergunta().trim().length() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe uma pergunta válida.");
        }

        String anoMes = YearMonth.now(ZONE_BR).toString();
        int limiteMes = (adminProduto && escritorioId == null)
            ? 1500
            : port.obterLimiteMensalPlano(escritorioId);

        int usadasAtuais;
        if (!adminProduto && escritorioId != null) {
            Integer consumido = port.tentarConsumirCotaMensal(escritorioId, anoMes, limiteMes);
            if (consumido == null) {
                throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Cota mensal de perguntas do plano atingida (" + limiteMes + "/" + limiteMes + "). Solicite ampliação ao suporte."
                );
            }
            usadasAtuais = consumido;
        } else {
            usadasAtuais = 0;
        }

        CotaIaResponse cota = new CotaIaResponse(usadasAtuais, limiteMes);
        String consultaCompleta = montarConsultaSegura(request);
        String chaveCache = (escritorioId != null ? escritorioId.toString() : "GLOBAL")
            + "|" + (request.modulo() != null ? request.modulo().trim().toLowerCase() : "")
            + "|" + NormalizadorFiscal.normalizar(consultaCompleta);

        EntradaCache entradaCache = cache.get(chaveCache);
        if (entradaCache != null && Instant.now().isBefore(entradaCache.expiraEm())) {
            PerguntaIaResponse cached = entradaCache.resposta();
            return new PerguntaIaResponse(
                cached.encontrou(),
                cached.resposta(),
                cached.fontes(),
                cota
            );
        }

        List<TrechoEncontrado> trechos = buscaService.buscar(escritorioId, consultaCompleta);
        if (trechos.isEmpty()) {
            return new PerguntaIaResponse(false, MENSAGEM_SEM_BASE, List.of(), cota);
        }

        String textoFinal = geradorResposta.gerar(request.pergunta(), montarContextoTela(request), trechos);
        List<FonteCitadaDto> fontes = trechos.stream()
            .map(t -> new FonteCitadaDto(t.fonte(), t.referencia()))
            .toList();

        PerguntaIaResponse resposta = new PerguntaIaResponse(true, textoFinal, fontes, cota);
        cache.put(chaveCache, new EntradaCache(resposta, Instant.now().plusSeconds(cacheTtlMinutos * 60)));
        return resposta;
    }

    public List<DocumentoConhecimentoResponse> listarDocumentosGlobais() {
        return port.listarDocumentosGlobais();
    }

    public DocumentoConhecimentoResponse criarDocumentoGlobal(DocumentoConhecimentoRequest req) {
        if (req.fonte() == null || req.fonte().isBlank() || req.referencia() == null || req.referencia().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sem fonte e referência, o conteúdo não pode entrar na base.");
        }
        DocumentoConhecimentoResponse salvo = port.criarDocumentoGlobal(req);
        cache.clear();
        return salvo;
    }

    public void desativarDocumentoGlobal(UUID id) {
        if (!port.desativarDocumentoGlobal(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Documento da base oficial não encontrado.");
        }
        cache.clear();
    }

    public void limparCache() {
        cache.clear();
    }

    private String montarConsultaSegura(PerguntaIaRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append(NormalizadorFiscal.mascararDadosSensiveis(req.pergunta()));

        ContextoTelaDto ctx = req.contextoTela();
        if (ctx != null) {
            if (ctx.codigoErro() != null && !ctx.codigoErro().isBlank()) {
                sb.append(" cStat ").append(ctx.codigoErro().replaceAll("[^0-9A-Za-z]", ""));
            }
            if (ctx.cst() != null && !ctx.cst().isBlank()) {
                sb.append(" CST ").append(ctx.cst().replaceAll("[^0-9A-Za-z]", ""));
            }
            if (ctx.cClassTrib() != null && !ctx.cClassTrib().isBlank()) {
                sb.append(" cClassTrib ").append(ctx.cClassTrib().replaceAll("[^0-9A-Za-z]", ""));
            }
        }
        if (req.modulo() != null && !req.modulo().isBlank()) {
            sb.append(" ").append(NormalizadorFiscal.normalizar(req.modulo()));
        }
        return sb.toString();
    }

    private String montarContextoTela(PerguntaIaRequest req) {
        StringBuilder sb = new StringBuilder();
        if (req.modulo() != null && !req.modulo().isBlank()) sb.append("Módulo: ").append(req.modulo()).append("; ");
        ContextoTelaDto ctx = req.contextoTela();
        if (ctx != null) {
            if (ctx.codigoErro() != null && !ctx.codigoErro().isBlank()) sb.append("cStat: ").append(ctx.codigoErro()).append("; ");
            if (ctx.cst() != null && !ctx.cst().isBlank()) sb.append("CST: ").append(ctx.cst()).append("; ");
            if (ctx.cClassTrib() != null && !ctx.cClassTrib().isBlank()) sb.append("cClassTrib: ").append(ctx.cClassTrib()).append(";");
        }
        return sb.toString().trim();
    }
}
