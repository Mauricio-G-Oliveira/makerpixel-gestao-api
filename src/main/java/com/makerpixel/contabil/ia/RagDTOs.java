package com.makerpixel.contabil.ia;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class RagDTOs {

    private RagDTOs() {}

    /**
     * Contexto opcional de tela. Aceita estritamente código de erro, CST e cClassTrib.
     * Qualquer outro campo (CNPJ, nome de cliente, valor de nota) é ignorado.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContextoTelaDto(
        String codigoErro,
        String cst,
        String cClassTrib
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PerguntaIaRequest(
        @NotBlank(message = "Informe sua pergunta.")
        @Size(max = 600, message = "A pergunta pode ter no máximo 600 caracteres.")
        String pergunta,
        String modulo,
        ContextoTelaDto contextoTela
    ) {}

    public record FonteCitadaDto(
        String fonte,
        String referencia
    ) {}

    public record CotaIaResponse(
        int usadas,
        int limite
    ) {}

    public record PerguntaIaResponse(
        boolean encontrou,
        String resposta,
        List<FonteCitadaDto> fontes,
        CotaIaResponse cota
    ) {}

    public record TrechoEncontrado(
        UUID trechoId,
        UUID documentoId,
        UUID escritorioId,
        String documentoTitulo,
        String categoria,
        String fonte,
        String referencia,
        String conteudo,
        String respostaPronta,
        double scoreFts,
        boolean codigoExatoEncontrado,
        double scoreFinal
    ) {
        public TrechoEncontrado comRanking(boolean temCodigoExato, double novoScore) {
            return new TrechoEncontrado(
                trechoId, documentoId, escritorioId, documentoTitulo, categoria,
                fonte, referencia, conteudo, respostaPronta, scoreFts, temCodigoExato, novoScore
            );
        }
    }

    public record SinonimoFiscalDto(
        String termoUsuario,
        String termoBase
    ) {}

    public record DocumentoConhecimentoRequest(
        @NotBlank(message = "Título é obrigatório.")
        @Size(max = 255)
        String titulo,
        @NotBlank(message = "Categoria é obrigatória.")
        @Pattern(
            regexp = "REFORMA_RTC|SEF_SC_NOTASYNC|AJUDA_SISTEMA|ESCRITORIO_INTERNO",
            message = "Categoria inválida. Use REFORMA_RTC, SEF_SC_NOTASYNC, AJUDA_SISTEMA ou ESCRITORIO_INTERNO."
        )
        String categoria,
        @NotBlank(message = "Fonte é obrigatória (sem fonte, não entra na base).")
        @Size(max = 255)
        String fonte,
        @NotBlank(message = "Referência é obrigatória (sem referência, não entra na base).")
        @Size(max = 150)
        String referencia,
        @NotBlank(message = "Conteúdo é obrigatório.")
        String conteudo,
        String respostaPronta
    ) {}

    public record DocumentoConhecimentoResponse(
        UUID id,
        String titulo,
        String categoria,
        String fonte,
        String referenciaPrincipal,
        boolean ativo,
        int totalTrechos,
        OffsetDateTime criadoEm
    ) {}
}
