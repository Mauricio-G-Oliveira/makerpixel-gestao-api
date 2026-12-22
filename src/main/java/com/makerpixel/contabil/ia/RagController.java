package com.makerpixel.contabil.ia;

import com.makerpixel.contabil.config.TenantContext;
import com.makerpixel.contabil.domain.Escritorio;
import com.makerpixel.contabil.ia.RagDTOs.*;
import com.makerpixel.contabil.repository.EscritorioRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class RagController {

    private final RagConsultaService ragConsultaService;
    private final EscritorioRepository escritorioRepository;

    public RagController(
        RagConsultaService ragConsultaService,
        EscritorioRepository escritorioRepository
    ) {
        this.ragConsultaService = ragConsultaService;
        this.escritorioRepository = escritorioRepository;
    }

    @PostMapping("/v1/ia/perguntar")
    public ResponseEntity<PerguntaIaResponse> perguntar(@Valid @RequestBody PerguntaIaRequest request) {
        if (TenantContext.getUserId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuário não autenticado.");
        }
        UUID escritorioId = TenantContext.getEscritorioId();
        boolean adminProduto = TenantContext.isAdminProduto();

        if (!adminProduto && escritorioId != null) {
            Escritorio esc = escritorioRepository.findById(escritorioId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Escritório não encontrado."));
            if (!esc.isAcessoValido()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Plano do escritório suspenso ou expirado.");
            }
        }

        return ResponseEntity.ok(
            ragConsultaService.perguntar(escritorioId, adminProduto, request)
        );
    }

    @GetMapping("/v1/ia/cota")
    public ResponseEntity<CotaIaResponse> obterCota() {
        if (TenantContext.getUserId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuário não autenticado.");
        }
        return ResponseEntity.ok(
            ragConsultaService.obterCota(
                TenantContext.getEscritorioId(),
                TenantContext.isAdminProduto()
            )
        );
    }

    @GetMapping("/admin/ia/documentos")
    @PreAuthorize("hasRole('ADMIN_PRODUTO')")
    public ResponseEntity<List<DocumentoConhecimentoResponse>> listarDocumentos() {
        return ResponseEntity.ok(ragConsultaService.listarDocumentosGlobais());
    }

    @PostMapping("/admin/ia/documentos")
    @PreAuthorize("hasRole('ADMIN_PRODUTO')")
    public ResponseEntity<DocumentoConhecimentoResponse> criarDocumento(
        @Valid @RequestBody DocumentoConhecimentoRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ragConsultaService.criarDocumentoGlobal(request));
    }

    @PatchMapping("/admin/ia/documentos/{id}/desativar")
    @PreAuthorize("hasRole('ADMIN_PRODUTO')")
    public ResponseEntity<Void> desativarDocumento(@PathVariable UUID id) {
        ragConsultaService.desativarDocumentoGlobal(id);
        return ResponseEntity.noContent().build();
    }
}
