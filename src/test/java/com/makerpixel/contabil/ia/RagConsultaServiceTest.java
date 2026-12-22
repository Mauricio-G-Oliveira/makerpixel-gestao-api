package com.makerpixel.contabil.ia;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.makerpixel.contabil.ia.RagDTOs.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RagConsultaServiceTest {

    @Mock
    private ConhecimentoBuscaPort port;

    private BuscaConhecimentoService buscaService;
    private RagConsultaService ragService;

    private final UUID escritorioA = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID escritorioB = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @BeforeEach
    void setup() {
        buscaService = new BuscaConhecimentoService(port, 0.15);
        ragService = new RagConsultaService(buscaService, port, new GeradorRespostaDesligado(), 60);
    }

    @Test
    @DisplayName("Isolamento multi-tenant: trecho privado de B nunca volta para A; trecho global volta para os dois")
    void isolamentoMultiTenant() {
        TrechoEncontrado global = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), null,
            "LC 214/2025", "REFORMA_RTC", "LC 214/2025, Anexo I", "cClassTrib 200003",
            "Cesta básica nacional alíquota zero 200003", "Cesta básica nacional possui redução de 100%.", 0.7, false, 0.0
        );
        TrechoEncontrado privadoA = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), escritorioA,
            "Manual Interno A", "ESCRITORIO_INTERNO", "Manual A", "Interno A",
            "Regra interna exclusiva escritorio A 200003", "Procedimento interno A.", 0.9, false, 0.0
        );
        TrechoEncontrado privadoB = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), escritorioB,
            "Manual Interno B", "ESCRITORIO_INTERNO", "Manual B", "Interno B",
            "Regra privada sigilosa escritorio B 200003", "Procedimento sigiloso B.", 0.99, false, 0.0
        );

        when(port.listarSinonimos()).thenReturn(List.of());
        when(port.buscarTrechosCandidatos(eq(escritorioA), anyString(), anyList(), anyInt()))
            .thenReturn(List.of(privadoB, privadoA, global));
        when(port.buscarTrechosCandidatos(eq(escritorioB), anyString(), anyList(), anyInt()))
            .thenReturn(List.of(privadoA, privadoB, global));

        List<TrechoEncontrado> paraA = buscaService.buscar(escritorioA, "Como usar 200003?");
        List<TrechoEncontrado> paraB = buscaService.buscar(escritorioB, "Como usar 200003?");

        assertTrue(paraA.stream().noneMatch(t -> escritorioB.equals(t.escritorioId())));
        assertTrue(paraA.stream().anyMatch(t -> t.escritorioId() == null));
        assertTrue(paraB.stream().noneMatch(t -> escritorioA.equals(t.escritorioId())));
        assertTrue(paraB.stream().anyMatch(t -> t.escritorioId() == null));
    }

    @Test
    @DisplayName("Cota: ao atingir o limite do plano, próxima pergunta retorna 429")
    void cotaExcedidaRetorna429() {
        when(port.obterLimiteMensalPlano(escritorioA)).thenReturn(100);
        when(port.tentarConsumirCotaMensal(eq(escritorioA), anyString(), eq(100))).thenReturn(null);

        PerguntaIaRequest req = new PerguntaIaRequest(
            "O que é erro 8002?",
            "notasync",
            new ContextoTelaDto("8002", null, null)
        );

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> ragService.perguntar(escritorioA, false, req)
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
        verify(port, never()).buscarTrechosCandidatos(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("Recusa honesta: pergunta fora da base retorna encontrou=false sem inventar resposta")
    void recusaHonestaQuandoSemTrecho() {
        when(port.obterLimiteMensalPlano(escritorioA)).thenReturn(400);
        when(port.tentarConsumirCotaMensal(eq(escritorioA), anyString(), eq(400))).thenReturn(6);
        when(port.listarSinonimos()).thenReturn(List.of());
        when(port.buscarTrechosCandidatos(eq(escritorioA), anyString(), anyList(), anyInt()))
            .thenReturn(List.of());

        PerguntaIaResponse res = ragService.perguntar(
            escritorioA,
            false,
            new PerguntaIaRequest("Qual a previsão do tempo em Florianópolis?", "inicio", null)
        );

        assertFalse(res.encontrou());
        assertTrue(res.fontes().isEmpty());
        assertTrue(res.resposta().contains("Não encontrei orientação verificada"));
        assertTrue(res.resposta().contains("Suporte MakerPixel"));
        assertTrue(res.resposta().contains("Calculadora RTC"));
        assertEquals(6, res.cota().usadas());
        assertEquals(400, res.cota().limite());
    }

    @Test
    @DisplayName("Código exato: pergunta com 8002 retorna trecho do cStat 8002 no topo antes do ranking textual")
    void erro8002SempreNoTopo() {
        TrechoEncontrado genericoAltoFts = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), null,
            "FAQ NotaSync", "AJUDA_SISTEMA", "Central de Ajuda", "FAQ geral",
            "Busca automatica SAT SEF horarios execucao", "O robo busca a cada 2 horas.", 0.98, false, 0.0
        );
        TrechoEncontrado trecho8002 = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), null,
            "Catálogo SEF/SC", "SEF_SC_NOTASYNC", "Boletim Técnico SEF/SC 2026/003", "cStat 8002",
            "cStat 8002 contador nao consta como contabilista vinculado no SAT da SEF/SC",
            "Acesse o portal SAT da SEF/SC e vincule o CPF/CNPJ do escritório.", 0.20, false, 0.0
        );

        when(port.listarSinonimos()).thenReturn(List.of());
        when(port.buscarTrechosCandidatos(eq(escritorioA), anyString(), anyList(), anyInt()))
            .thenReturn(List.of(genericoAltoFts, trecho8002));

        List<TrechoEncontrado> res = buscaService.buscar(escritorioA, "Deu erro 8002 no SAT");

        assertFalse(res.isEmpty());
        assertEquals("cStat 8002", res.get(0).referencia());
        assertTrue(res.get(0).codigoExatoEncontrado());
    }

    @Test
    @DisplayName("Sinônimo: pergunta com termo do usuário encontra o trecho pelo termo da base")
    void sinonimoFiscalExpandeBusca() {
        when(port.listarSinonimos()).thenReturn(List.of(
            new SinonimoFiscalDto("nota cancelada", "cancelamento")
        ));
        TrechoEncontrado trechoCancelamento = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), null,
            "FAQ NotaSync", "AJUDA_SISTEMA", "Central de Ajuda (faq.js)", "FAQ notasync-cancelamentos",
            "Eventos 110111 110112 cancelamento NFC-e situação CANCELADA",
            "O NotaSync lê o evento e marca a nota como CANCELADA.", 0.6, false, 0.0
        );
        when(port.buscarTrechosCandidatos(eq(escritorioA), contains("cancelamento"), anyList(), anyInt()))
            .thenReturn(List.of(trechoCancelamento));

        List<TrechoEncontrado> res = buscaService.buscar(escritorioA, "Como tratar nota cancelada?");

        assertEquals(1, res.size());
        assertEquals("FAQ notasync-cancelamentos", res.get(0).referencia());
    }

    @Test
    @DisplayName("Seed idempotente: rodar a carga duas vezes não duplica documento nem trecho")
    void seedIdempotenteNaoDuplica() {
        Set<UUID> docsInseridos = new HashSet<>();
        Set<UUID> trechosInseridos = new HashSet<>();

        JdbcTemplate fakeJdbc = mock(JdbcTemplate.class);
        when(fakeJdbc.update(contains("INSERT INTO conhecimento_documento"), any(Object[].class)))
            .thenAnswer(inv -> {
                UUID id = inv.getArgument(1);
                return docsInseridos.add(id) ? 1 : 0;
            });
        when(fakeJdbc.update(contains("INSERT INTO conhecimento_trecho"), any(Object[].class)))
            .thenAnswer(inv -> {
                UUID id = inv.getArgument(1);
                return trechosInseridos.add(id) ? 1 : 0;
            });

        SeedBaseConhecimentoService seeder = new SeedBaseConhecimentoService(fakeJdbc);
        UUID docId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID trechoId = UUID.fromString("20000000-0000-0000-0000-000000000001");

        var docs = List.of(new SeedBaseConhecimentoService.ItemSeedDocumento(docId, "FAQ", "AJUDA_SISTEMA", "faq.js"));
        var trechos = List.of(new SeedBaseConhecimentoService.ItemSeedTrecho(trechoId, docId, 1, "FAQ 1", "conteudo", "resposta"));

        int primeiraCarga = seeder.aplicarCargaIdempotente(docs, trechos);
        int segundaCarga = seeder.aplicarCargaIdempotente(docs, trechos);

        assertEquals(2, primeiraCarga);
        assertEquals(0, segundaCarga);
        assertEquals(1, docsInseridos.size());
        assertEquals(1, trechosInseridos.size());
    }

    @Test
    @DisplayName("ContextoTela ignora CNPJ, nome de cliente e valor quando desserializado e cache evita nova busca")
    void contextoTelaIgnoraDadosSensiveisECacheFunciona() throws Exception {
        String jsonComDadosSensiveis = """
            {
              "pergunta": "Qual a regra do CST 200 e cClassTrib 200003?",
              "modulo": "ibs-cbs",
              "contextoTela": {
                "cst": "200",
                "cClassTrib": "200003",
                "cnpj": "11.222.333/0001-81",
                "nomeCliente": "Empresa Secreta",
                "valorNota": 12500.50
              }
            }
            """;

        ObjectMapper mapper = new ObjectMapper();
        PerguntaIaRequest req = mapper.readValue(jsonComDadosSensiveis, PerguntaIaRequest.class);
        assertEquals("200", req.contextoTela().cst());
        assertEquals("200003", req.contextoTela().cClassTrib());

        when(port.obterLimiteMensalPlano(escritorioA)).thenReturn(400);
        when(port.tentarConsumirCotaMensal(eq(escritorioA), anyString(), eq(400))).thenReturn(1, 2);
        when(port.listarSinonimos()).thenReturn(List.of());

        TrechoEncontrado trecho = new TrechoEncontrado(
            UUID.randomUUID(), UUID.randomUUID(), null,
            "LC 214/2025", "REFORMA_RTC", "LC 214/2025, Anexo I", "cClassTrib 200003 (CST 200)",
            "Cesta básica nacional redução 100% CST 200 cClassTrib 200003",
            "Cesta básica nacional possui redução de 100%.", 0.8, false, 0.0
        );
        when(port.buscarTrechosCandidatos(eq(escritorioA), anyString(), anyList(), anyInt()))
            .thenReturn(List.of(trecho));

        PerguntaIaResponse r1 = ragService.perguntar(escritorioA, false, req);
        PerguntaIaResponse r2 = ragService.perguntar(escritorioA, false, req);

        assertTrue(r1.encontrou());
        assertEquals(r1.resposta(), r2.resposta());
        verify(port, times(1)).buscarTrechosCandidatos(eq(escritorioA), anyString(), anyList(), anyInt());
    }

    @Test
    @DisplayName("Bloqueia cadastro na base global sem Fonte ou Referência")
    void bloqueiaDocumentoSemFonteOuReferencia() {
        DocumentoConhecimentoRequest semFonte = new DocumentoConhecimentoRequest(
            "Titulo", "REFORMA_RTC", "   ", "Art. 343", "Conteudo", "Resposta"
        );
        assertThrows(ResponseStatusException.class, () -> ragService.criarDocumentoGlobal(semFonte));
    }
}
