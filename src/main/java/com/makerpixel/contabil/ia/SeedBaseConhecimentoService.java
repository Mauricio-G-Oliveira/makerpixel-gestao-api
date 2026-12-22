package com.makerpixel.contabil.ia;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Serviço auxiliar para carga/reaplicação idempotente da base oficial de conhecimento.
 * Utiliza chaves determinísticas + ON CONFLICT DO NOTHING para garantir que
 * executar a carga múltiplas vezes nunca duplique documentos ou trechos.
 */
@Service
public class SeedBaseConhecimentoService {

    public record ItemSeedDocumento(UUID id, String titulo, String categoria, String fonte) {}
    public record ItemSeedTrecho(UUID id, UUID documentoId, int ordem, String referencia, String conteudo, String respostaPronta) {}

    private final JdbcTemplate jdbc;

    public SeedBaseConhecimentoService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public int aplicarCargaIdempotente(List<ItemSeedDocumento> documentos, List<ItemSeedTrecho> trechos) {
        int inseridos = 0;
        for (ItemSeedDocumento doc : documentos) {
            if (doc.fonte() == null || doc.fonte().isBlank()) {
                throw new IllegalArgumentException("Todo documento da base precisa de Fonte.");
            }
            inseridos += jdbc.update(
                "INSERT INTO conhecimento_documento (id, escritorio_id, titulo, categoria, fonte, ativo) " +
                "VALUES (?, NULL, ?, ?, ?, TRUE) ON CONFLICT (id) DO NOTHING",
                doc.id(), doc.titulo(), doc.categoria(), doc.fonte()
            );
        }

        for (ItemSeedTrecho tr : trechos) {
            if (tr.referencia() == null || tr.referencia().isBlank()) {
                throw new IllegalArgumentException("Todo trecho da base precisa de Referência.");
            }
            inseridos += jdbc.update(
                "INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) " +
                "VALUES (?, ?, NULL, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                tr.id(), tr.documentoId(), tr.ordem(), tr.referencia(), tr.conteudo(), tr.respostaPronta()
            );
        }
        return inseridos;
    }
}
