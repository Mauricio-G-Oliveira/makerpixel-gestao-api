package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.ia.RagDTOs.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
public class ConhecimentoBuscaJdbcRepository implements ConhecimentoBuscaPort {

    private static final int CHUNK_MAX_CHARS = 1000;
    private static final int CHUNK_OVERLAP = 150;

    private final JdbcTemplate jdbc;

    public ConhecimentoBuscaJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TrechoEncontrado> buscarTrechosCandidatos(
        UUID escritorioId,
        String textoFts,
        List<String> codigosExatos,
        int limite
    ) {
        StringBuilder sql = new StringBuilder();
        List<Object> params = new ArrayList<>();

        String consultaFts = textoFts != null ? textoFts.trim() : "";
        boolean temFts = !consultaFts.isBlank();
        List<String> codigos = codigosExatos != null ? codigosExatos : List.of();

        sql.append("SELECT t.id AS trecho_id, t.documento_id, t.escritorio_id, ");
        sql.append("d.titulo AS documento_titulo, d.categoria, d.fonte, t.referencia, ");
        sql.append("t.conteudo, t.resposta_pronta, ");

        if (temFts) {
            sql.append("COALESCE(ts_rank(t.busca_fts, websearch_to_tsquery('portuguese', ?)), 0.0) AS score_fts ");
            params.add(consultaFts);
        } else {
            sql.append("0.0::double precision AS score_fts ");
        }

        sql.append("FROM conhecimento_trecho t ");
        sql.append("JOIN conhecimento_documento d ON d.id = t.documento_id ");
        sql.append("WHERE d.ativo = TRUE ");

        if (escritorioId == null) {
            sql.append("AND t.escritorio_id IS NULL ");
        } else {
            sql.append("AND (t.escritorio_id IS NULL OR t.escritorio_id = ?) ");
            params.add(escritorioId);
        }

        if (temFts || !codigos.isEmpty()) {
            sql.append("AND ( ");
            boolean precisaOr = false;
            if (temFts) {
                sql.append("t.busca_fts @@ websearch_to_tsquery('portuguese', ?) ");
                params.add(consultaFts);
                precisaOr = true;
            }
            for (String codigo : codigos) {
                if (precisaOr) sql.append("OR ");
                sql.append("(coalesce(t.referencia, '') || ' ' || t.conteudo) ILIKE ? ");
                params.add("%" + codigo + "%");
                precisaOr = true;
            }
            sql.append(") ");
        }

        sql.append("ORDER BY score_fts DESC, t.ordem ASC LIMIT ?");
        params.add(Math.max(1, Math.min(limite, 30)));

        return jdbc.query(sql.toString(), this::mapTrecho, params.toArray());
    }

    private TrechoEncontrado mapTrecho(ResultSet rs, int rowNum) throws SQLException {
        return new TrechoEncontrado(
            rs.getObject("trecho_id", UUID.class),
            rs.getObject("documento_id", UUID.class),
            rs.getObject("escritorio_id", UUID.class),
            rs.getString("documento_titulo"),
            rs.getString("categoria"),
            rs.getString("fonte"),
            rs.getString("referencia"),
            rs.getString("conteudo"),
            rs.getString("resposta_pronta"),
            rs.getDouble("score_fts"),
            false,
            0.0
        );
    }

    @Override
    public List<SinonimoFiscalDto> listarSinonimos() {
        return jdbc.query(
            "SELECT termo_usuario, termo_base FROM sinonimo_fiscal",
            (rs, rowNum) -> new SinonimoFiscalDto(rs.getString("termo_usuario"), rs.getString("termo_base"))
        );
    }

    @Override
    public int obterLimiteMensalPlano(UUID escritorioId) {
        if (escritorioId == null) return 1500;
        Integer limite = jdbc.query(
            "SELECT COALESCE(p.limite_perguntas_ia_mes, 100) AS limite " +
            "FROM escritorio e LEFT JOIN plano p ON p.id = e.plano_id WHERE e.id = ?",
            rs -> rs.next() ? rs.getInt("limite") : 100,
            escritorioId
        );
        return limite != null ? limite : 100;
    }

    @Override
    public int obterPerguntasRealizadasMes(UUID escritorioId, String anoMes) {
        if (escritorioId == null) return 0;
        Integer usadas = jdbc.query(
            "SELECT perguntas_realizadas FROM ia_uso_mensal WHERE escritorio_id = ? AND ano_mes = ?",
            rs -> rs.next() ? rs.getInt("perguntas_realizadas") : 0,
            escritorioId,
            anoMes
        );
        return usadas != null ? usadas : 0;
    }

    @Override
    @Transactional
    public Integer tentarConsumirCotaMensal(UUID escritorioId, String anoMes, int limiteMes) {
        if (escritorioId == null) return 0;

        jdbc.update(
            "INSERT INTO ia_uso_mensal (escritorio_id, ano_mes, perguntas_realizadas, atualizado_em) " +
            "VALUES (?, ?, 0, NOW()) ON CONFLICT (escritorio_id, ano_mes) DO NOTHING",
            escritorioId,
            anoMes
        );

        return jdbc.query(
            "UPDATE ia_uso_mensal " +
            "SET perguntas_realizadas = perguntas_realizadas + 1, atualizado_em = NOW() " +
            "WHERE escritorio_id = ? AND ano_mes = ? AND perguntas_realizadas < ? " +
            "RETURNING perguntas_realizadas",
            rs -> rs.next() ? rs.getInt("perguntas_realizadas") : null,
            escritorioId,
            anoMes,
            limiteMes
        );
    }

    @Override
    public List<DocumentoConhecimentoResponse> listarDocumentosGlobais() {
        return jdbc.query(
            "SELECT d.id, d.titulo, d.categoria, d.fonte, d.ativo, d.criado_em, " +
            "(SELECT t.referencia FROM conhecimento_trecho t WHERE t.documento_id = d.id ORDER BY t.ordem ASC LIMIT 1) AS ref_principal, " +
            "(SELECT COUNT(*) FROM conhecimento_trecho t WHERE t.documento_id = d.id) AS total_trechos " +
            "FROM conhecimento_documento d WHERE d.escritorio_id IS NULL ORDER BY d.criado_em DESC",
            (rs, rowNum) -> new DocumentoConhecimentoResponse(
                rs.getObject("id", UUID.class),
                rs.getString("titulo"),
                rs.getString("categoria"),
                rs.getString("fonte"),
                rs.getString("ref_principal"),
                rs.getBoolean("ativo"),
                rs.getInt("total_trechos"),
                rs.getObject("criado_em", OffsetDateTime.class)
            )
        );
    }

    @Override
    @Transactional
    public DocumentoConhecimentoResponse criarDocumentoGlobal(DocumentoConhecimentoRequest req) {
        UUID docId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO conhecimento_documento (id, escritorio_id, titulo, categoria, fonte, ativo) " +
            "VALUES (?, NULL, ?, ?, ?, TRUE)",
            docId,
            req.titulo().trim(),
            req.categoria().trim(),
            req.fonte().trim()
        );

        List<String> blocos = fragmentarTexto(req.conteudo().trim());
        int ordem = 1;
        String respPronta = (req.respostaPronta() != null && !req.respostaPronta().isBlank())
            ? req.respostaPronta().trim()
            : null;
        for (String bloco : blocos) {
            jdbc.update(
                "INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) " +
                "VALUES (?, ?, NULL, ?, ?, ?, ?) ON CONFLICT (documento_id, ordem) DO NOTHING",
                UUID.randomUUID(),
                docId,
                ordem++,
                req.referencia().trim(),
                bloco,
                respPronta
            );
        }

        return new DocumentoConhecimentoResponse(
            docId,
            req.titulo().trim(),
            req.categoria().trim(),
            req.fonte().trim(),
            req.referencia().trim(),
            true,
            blocos.size(),
            OffsetDateTime.now()
        );
    }

    @Override
    @Transactional
    public boolean desativarDocumentoGlobal(UUID id) {
        int atualizados = jdbc.update(
            "UPDATE conhecimento_documento SET ativo = FALSE WHERE id = ? AND escritorio_id IS NULL",
            id
        );
        return atualizados > 0;
    }

    static List<String> fragmentarTexto(String texto) {
        if (texto == null || texto.isBlank()) return List.of();
        if (texto.length() <= CHUNK_MAX_CHARS) return List.of(texto);

        List<String> chunks = new ArrayList<>();
        int inicio = 0;
        while (inicio < texto.length()) {
            int fim = Math.min(texto.length(), inicio + CHUNK_MAX_CHARS);
            chunks.add(texto.substring(inicio, fim).trim());
            if (fim >= texto.length()) break;
            inicio = Math.max(inicio + 1, fim - CHUNK_OVERLAP);
        }
        return chunks;
    }
}
