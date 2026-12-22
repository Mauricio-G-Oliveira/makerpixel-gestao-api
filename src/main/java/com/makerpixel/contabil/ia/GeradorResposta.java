package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.TrechoEncontrado;

import java.util.List;

/**
 * Contrato para geração da resposta final a partir dos trechos recuperados.
 * Fase 1 (custo zero): implementa apenas montagem determinística das respostas cadastradas.
 * Fase 2 (com cliente pagante): implementação via API externa quando IA_GERACAO_ATIVA=true.
 */
public interface GeradorResposta {

    boolean isGeracaoExternaAtiva();

    String gerar(String pergunta, String contextoTela, List<TrechoEncontrado> trechos);
}
