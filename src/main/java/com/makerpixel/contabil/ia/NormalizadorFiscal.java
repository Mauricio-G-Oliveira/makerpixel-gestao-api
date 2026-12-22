package com.makerpixel.contabil.ia;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utilitário determinístico para normalização de texto fiscal em português,
 * extração de códigos exatos (cStat, CST, cClassTrib) e mascaramento de dados sensíveis.
 */
public final class NormalizadorFiscal {

    private static final Pattern PADRAO_ACENTOS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern PADRAO_CODIGO = Pattern.compile("\\b\\d{3,6}\\b");
    private static final Pattern PADRAO_CNPJ_MASCARA = Pattern.compile("\\b\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2}\\b|\\b\\d{14}\\b");

    private static final Set<String> STOP_WORDS = Set.of(
        "o", "a", "os", "as", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
        "um", "uma", "por", "para", "com", "sem", "que", "como", "qual", "quais", "porque",
        "e", "ou", "se", "ao", "aos", "meu", "minha", "esse", "essa", "isso",
        "esta", "este", "sobre", "faco", "pode", "ter", "tem", "sao", "vai"
    );

    private NormalizadorFiscal() {}

    public static String normalizar(String texto) {
        if (texto == null) return "";
        String semAcento = PADRAO_ACENTOS.matcher(
            Normalizer.normalize(texto, Normalizer.Form.NFD)
        ).replaceAll("");
        return semAcento
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s]", " ")
            .replaceAll("\\s+", " ")
            .trim();
    }

    public static List<String> extrairCodigosExatos(String texto) {
        if (texto == null || texto.isBlank()) return List.of();
        Set<String> codigos = new LinkedHashSet<>();
        Matcher matcher = PADRAO_CODIGO.matcher(texto);
        while (matcher.find()) {
            codigos.add(matcher.group());
        }
        return List.copyOf(codigos);
    }

    public static List<String> tokenizarRelevantes(String textoNormalizado) {
        if (textoNormalizado == null || textoNormalizado.isBlank()) return List.of();
        List<String> tokens = new ArrayList<>();
        for (String t : textoNormalizado.split("\\s+")) {
            if (t.length() >= 2 && !STOP_WORDS.contains(t)) {
                tokens.add(t);
            }
        }
        return tokens;
    }

    /**
     * Mascara eventuais CNPJs digitados acidentalmente antes de montar logs, cache ou futuro prompt de Fase 2.
     */
    public static String mascararDadosSensiveis(String texto) {
        if (texto == null) return "";
        return PADRAO_CNPJ_MASCARA.matcher(texto).replaceAll("[CNPJ_OMITIDO]");
    }
}
