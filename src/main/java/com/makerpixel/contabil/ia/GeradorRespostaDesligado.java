package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.TrechoEncontrado;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Implementação padrão da Etapa 1 (IA_GERACAO_ATIVA=false).
 * Monta a resposta exclusivamente com resposta_pronta/conteudo cadastrados na base,
 * citando [Fonte · Referência] de cada trecho recuperado, sem geração externa.
 */
@Component
@ConditionalOnProperty(name = "ia.geracao-ativa", havingValue = "false", matchIfMissing = true)
public class GeradorRespostaDesligado implements GeradorResposta {

    @Override
    public boolean isGeracaoExternaAtiva() {
        return false;
    }

    @Override
    public String gerar(String pergunta, String contextoTela, List<TrechoEncontrado> trechos) {
        if (trechos == null || trechos.isEmpty()) {
            return "";
        }

        TrechoEncontrado principal = trechos.get(0);
        String textoPrincipal = textoExibicao(principal);

        StringBuilder sb = new StringBuilder();
        sb.append(textoPrincipal);
        sb.append("\n[").append(principal.fonte()).append(" · ").append(principal.referencia()).append("]");

        if (trechos.size() > 1) {
            sb.append("\n\nOutras orientações relacionadas:");
            for (int i = 1; i < trechos.size(); i++) {
                TrechoEncontrado extra = trechos.get(i);
                sb.append("\n• ").append(textoExibicao(extra));
                sb.append(" [").append(extra.fonte()).append(" · ").append(extra.referencia()).append("]");
            }
        }
        return sb.toString();
    }

    private String textoExibicao(TrechoEncontrado t) {
        if (t.respostaPronta() != null && !t.respostaPronta().isBlank()) {
            return t.respostaPronta().trim();
        }
        return t.conteudo() != null ? t.conteudo().trim() : "";
    }
}
