package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.*;

import java.util.List;
import java.util.UUID;

public interface ConhecimentoBuscaPort {

    List<TrechoEncontrado> buscarTrechosCandidatos(
        UUID escritorioId,
        String textoFts,
        List<String> codigosExatos,
        int limite
    );

    List<SinonimoFiscalDto> listarSinonimos();

    int obterLimiteMensalPlano(UUID escritorioId);

    int obterPerguntasRealizadasMes(UUID escritorioId, String anoMes);

    /**
     * Incrementa uso mensal atomicamente somente se perguntas_realizadas < limiteMes.
     * Retorna o novo total se conseguiu consumir a cota, ou null se a cota já estava esgotada.
     */
    Integer tentarConsumirCotaMensal(UUID escritorioId, String anoMes, int limiteMes);

    List<DocumentoConhecimentoResponse> listarDocumentosGlobais();

    DocumentoConhecimentoResponse criarDocumentoGlobal(DocumentoConhecimentoRequest request);

    boolean desativarDocumentoGlobal(UUID id);
}
