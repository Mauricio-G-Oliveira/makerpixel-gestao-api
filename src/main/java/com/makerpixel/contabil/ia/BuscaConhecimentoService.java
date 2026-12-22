package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.SinonimoFiscalDto;
import com.makerpixel.contabil.ia.RagDTOs.TrechoEncontrado;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Serviço de busca da Etapa 1 (custo zero):
 * 1) Normaliza pergunta e aplica sinônimos fiscais;
 * 2) Prioriza código exato (8002, 657, 110, CST, cClassTrib) no topo antes do ranking textual;
 * 3) Aplica busca textual em português (ts_rank);
 * 4) Filtra estritamente (escritorio_id IS NULL OR escritorio_id = :escritorioId);
 * 5) Retorna no máximo 6 trechos acima do limiar configurável.
 */
@Service
public class BuscaConhecimentoService {

    private static final int TOP_K = 6;

    private final ConhecimentoBuscaPort port;
    private final double limiarRelevancia;

    public BuscaConhecimentoService(
        ConhecimentoBuscaPort port,
        @Value("${ia.limiar-relevancia:0.15}") double limiarRelevancia
    ) {
        this.port = port;
        this.limiarRelevancia = limiarRelevancia;
    }

    public List<TrechoEncontrado> buscar(UUID escritorioId, String consultaBruta) {
        String consultaSegura = NormalizadorFiscal.mascararDadosSensiveis(consultaBruta);
        String consultaNormalizada = NormalizadorFiscal.normalizar(consultaSegura);
        if (consultaNormalizada.isBlank()) {
            return List.of();
        }

        List<String> codigosExatos = new ArrayList<>(NormalizadorFiscal.extrairCodigosExatos(consultaSegura));
        List<String> tokensUsuario = NormalizadorFiscal.tokenizarRelevantes(consultaNormalizada);

        Set<String> termosExpandidos = new LinkedHashSet<>(tokensUsuario);
        for (SinonimoFiscalDto sin : port.listarSinonimos()) {
            String termoUsrNorm = NormalizadorFiscal.normalizar(sin.termoUsuario());
            if (!termoUsrNorm.isBlank() && consultaNormalizada.contains(termoUsrNorm)) {
                String termoBaseNorm = NormalizadorFiscal.normalizar(sin.termoBase());
                for (String token : NormalizadorFiscal.tokenizarRelevantes(termoBaseNorm)) {
                    termosExpandidos.add(token);
                }
                for (String codigoSin : NormalizadorFiscal.extrairCodigosExatos(sin.termoBase())) {
                    if (!codigosExatos.contains(codigoSin)) {
                        codigosExatos.add(codigoSin);
                    }
                }
            }
        }

        String consultaFts = String.join(" OR ", termosExpandidos);
        List<TrechoEncontrado> candidatos = port.buscarTrechosCandidatos(
            escritorioId,
            consultaFts,
            codigosExatos,
            24
        );

        if (candidatos == null || candidatos.isEmpty()) {
            return List.of();
        }

        return candidatos.stream()
            .filter(t -> t.escritorioId() == null || (escritorioId != null && t.escritorioId().equals(escritorioId)))
            .map(t -> ranquearTrecho(t, termosExpandidos, codigosExatos))
            .filter(t -> t.scoreFinal() >= limiarRelevancia)
            .sorted(
                Comparator.comparing(TrechoEncontrado::codigoExatoEncontrado).reversed()
                    .thenComparing(Comparator.comparingDouble(TrechoEncontrado::scoreFinal).reversed())
            )
            .limit(TOP_K)
            .toList();
    }

    private TrechoEncontrado ranquearTrecho(
        TrechoEncontrado trecho,
        Set<String> termosExpandidos,
        List<String> codigosExatos
    ) {
        String referenciaNorm = NormalizadorFiscal.normalizar(trecho.referencia());
        String conteudoNorm = NormalizadorFiscal.normalizar(trecho.conteudo());
        String alvoCompleto = (referenciaNorm + " " + conteudoNorm + " " +
            NormalizadorFiscal.normalizar(trecho.respostaPronta())).trim();

        boolean temCodigoExato = false;
        double bonusCodigo = 0.0;

        for (String codigo : codigosExatos) {
            if (referenciaNorm.contains(codigo)) {
                temCodigoExato = true;
                bonusCodigo += 2.0;
            } else if (conteudoNorm.contains(codigo)) {
                temCodigoExato = true;
                bonusCodigo += 1.2;
            }
        }

        double scoreTextual = Math.max(0.0, trecho.scoreFts());
        if (!termosExpandidos.isEmpty()) {
            long acertos = termosExpandidos.stream()
                .filter(tok -> tok.length() >= 3 && alvoCompleto.contains(tok))
                .count();
            scoreTextual += (double) acertos / (double) Math.max(1, termosExpandidos.size());
        }

        double scoreTotal = Math.round((bonusCodigo + scoreTextual) * 1000.0) / 1000.0;
        return trecho.comRanking(temCodigoExato, scoreTotal);
    }
}
