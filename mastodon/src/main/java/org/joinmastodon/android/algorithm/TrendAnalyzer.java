package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Analisador de tendências para identificar conteúdo emergente.
 * 
 * Detecta:
 * - Hashtags em ascensão (crescimento de frequência)
 * - Tópicos emergentes (novos tópicos com crescimento rápido)
 * - Padrões temporais (aumento de engajamento ao longo do tempo)
 */
public class TrendAnalyzer {
    
    /**
     * Analisa tendências em uma lista de posts.
     * 
     * @param posts Lista de posts para análise
     * @param timeWindowHours Janela de tempo em horas para análise (ex: 24 = últimas 24 horas)
     * @return Mapa de hashtag -> score de tendência (0.0 a 1.0)
     */
    public Map<String, Double> analyzeTrends(List<Status> posts, int timeWindowHours) {
        if (posts == null || posts.isEmpty()) {
            return new HashMap<>();
        }
        
        Instant now = Instant.now();
        Instant windowStart = now.minusSeconds(timeWindowHours * 3600L);
        
        // Filtrar posts dentro da janela de tempo
        List<Status> recentPosts = posts.stream()
                .filter(post -> {
                    Status content = post.reblog != null ? post.reblog : post;
                    return content.createdAt != null && content.createdAt.isAfter(windowStart);
                })
                .collect(Collectors.toList());
        
        if (recentPosts.isEmpty()) {
            return new HashMap<>();
        }
        
        // Dividir janela em períodos para análise de crescimento
        int numPeriods = 4; // Dividir em 4 períodos
        long periodDuration = (timeWindowHours > 0) ? (timeWindowHours * 3600L / numPeriods) : 3600L; // Default to 1 hour per period if timeWindow is 0
        
        // Contar frequência de hashtags por período
        Map<String, List<Integer>> hashtagFrequencyByPeriod = new HashMap<>();
        
        for (Status post : recentPosts) {
            Status content = post.reblog != null ? post.reblog : post;
            if (content.tags == null || content.createdAt == null) continue;
            
            // Determinar período (0 = mais antigo, numPeriods-1 = mais recente)
            long secondsSinceStart = content.createdAt.getEpochSecond() - windowStart.getEpochSecond();
            int period = (int) (secondsSinceStart / periodDuration);
            period = Math.min(period, numPeriods - 1); // Clamp to valid range
            
            for (Hashtag tag : content.tags) {
                if (tag == null || tag.name == null) continue;
                String hashtag = tag.name.toLowerCase();
                hashtagFrequencyByPeriod.putIfAbsent(hashtag, new ArrayList<>());
                List<Integer> frequencies = hashtagFrequencyByPeriod.get(hashtag);
                
                // Garantir que a lista tem o tamanho correto
                while (frequencies.size() <= period) {
                    frequencies.add(0);
                }
                
                frequencies.set(period, frequencies.get(period) + 1);
            }
        }
        
        // Calcular score de tendência para cada hashtag
        Map<String, Double> trendScores = new HashMap<>();
        
        for (Map.Entry<String, List<Integer>> entry : hashtagFrequencyByPeriod.entrySet()) {
            String hashtag = entry.getKey();
            List<Integer> frequencies = entry.getValue();
            
            // Preencher períodos faltantes com 0
            while (frequencies.size() < numPeriods) {
                frequencies.add(0);
            }
            
            // Converter para List<Double> e calcular score
            List<Double> doubleValues = frequencies.stream()
                    .map(Integer::doubleValue)
                    .collect(Collectors.toList());
            
            double trendScore = calculateTrendScore(doubleValues);
            if (trendScore > 0.0) {
                trendScores.put(hashtag, trendScore);
            }
        }
        
        return trendScores;
    }
    
    /**
     * Calcula score de tendência baseado em valores numéricos ao longo dos períodos.
     * Preserva precisão double para valores decimais (ex: engajamento médio).
     * 
     * Score aumenta se:
     * - Valores aumentam ao longo do tempo (crescimento)
     * - Valores recentes são altos (popularidade atual)
     * 
     * @param values Lista de valores por período (0 = mais antigo, último = mais recente)
     * @return Score de 0.0 (sem tendência) a 1.0 (tendência forte)
     */
    private double calculateTrendScore(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return 0.0;
        }
        
        int numPeriods = values.size();
        if (numPeriods < 2) {
            // Se há apenas um período, usar valor como base
            return Math.min(1.0, values.get(0) / 10.0);
        }
        
        // Calcular crescimento linear (slope)
        double sumX = 0.0;
        double sumY = 0.0;
        double sumXY = 0.0;
        double sumX2 = 0.0;
        
        for (int i = 0; i < numPeriods; i++) {
            double x = i;
            double y = values.get(i);
            sumX += x;
            sumY += y;
            sumXY += x * y;
            sumX2 += x * x;
        }
        
        // Calcular slope (crescimento)
        double n = numPeriods;
        double denominator = (n * sumX2 - sumX * sumX);
        if (Math.abs(denominator) < 1e-10) {
            // Evitar divisão por zero (todos os períodos têm o mesmo valor de x)
            double fallbackValue = Math.min(1.0, values.get(numPeriods - 1) / 10.0);
            // Validar valor de fallback
            if (Double.isNaN(fallbackValue) || Double.isInfinite(fallbackValue) || fallbackValue < 0.0) {
                return 0.0;
            }
            return fallbackValue;
        }
        double slope = (n * sumXY - sumX * sumY) / denominator;
        
        // Validar slope antes de normalizar
        if (Double.isNaN(slope) || Double.isInfinite(slope)) {
            return 0.0;
        }
        
        // Normalizar slope (assumindo que máximo crescimento seria de 0 a 10 posts por período)
        double normalizedSlope = Math.max(0.0, Math.min(1.0, slope / 5.0));
        
        // Validar normalizedSlope
        if (Double.isNaN(normalizedSlope) || Double.isInfinite(normalizedSlope)) {
            normalizedSlope = 0.0;
        }
        
        // Calcular valor recente (últimos 2 períodos)
        double recentValue = 0.0;
        if (numPeriods >= 2) {
            recentValue = values.get(numPeriods - 1) + values.get(numPeriods - 2);
        } else {
            recentValue = values.get(numPeriods - 1);
        }
        
        // Validar recentValue
        if (Double.isNaN(recentValue) || Double.isInfinite(recentValue) || recentValue < 0.0) {
            recentValue = 0.0;
        }
        
        // Normalizar valor recente (assumindo que 10+ é muito popular)
        double normalizedRecentValue = Math.min(1.0, recentValue / 10.0);
        
        // Validar normalizedRecentValue
        if (Double.isNaN(normalizedRecentValue) || Double.isInfinite(normalizedRecentValue) || normalizedRecentValue < 0.0) {
            normalizedRecentValue = 0.0;
        }
        
        // Score combinado: 60% crescimento, 40% valor recente
        double trendScore = (normalizedSlope * 0.6) + (normalizedRecentValue * 0.4);
        
        // Validar trendScore final
        if (Double.isNaN(trendScore) || Double.isInfinite(trendScore) || trendScore < 0.0) {
            return 0.0;
        }
        
        return Math.max(0.0, Math.min(1.0, trendScore));
    }
    
    /**
     * Calcula score de tendência para um post específico.
     * 
     * @param post Post para analisar
     * @param trendScores Mapa de hashtag -> score de tendência (retornado por analyzeTrends)
     * @return Score de tendência do post (0.0 a 1.0)
     */
    public double getPostTrendScore(Status post, Map<String, Double> trendScores) {
        if (post == null || trendScores == null || trendScores.isEmpty()) {
            return 0.0;
        }
        
        Status content = post.reblog != null ? post.reblog : post;
        if (content.tags == null || content.tags.isEmpty()) {
            return 0.0;
        }
        
        // Calcular score médio das hashtags do post
        double sum = 0.0;
        int count = 0;
        
        for (Hashtag tag : content.tags) {
            if (tag == null || tag.name == null) continue;
            String hashtag = tag.name.toLowerCase();
            if (trendScores.containsKey(hashtag)) {
                sum += trendScores.get(hashtag);
                count++;
            }
        }
        
        if (count == 0) {
            return 0.0;
        }
        
        double result = sum / count;
        
        // Validar resultado antes de retornar
        if (Double.isNaN(result) || Double.isInfinite(result) || result < 0.0) {
            return 0.0;
        }
        
        return result;
    }
    
    /**
     * Analisa crescimento de engajamento ao longo do tempo.
     * 
     * @param posts Lista de posts para análise
     * @param timeWindowHours Janela de tempo em horas
     * @return Mapa de post ID -> score de crescimento (0.0 a 1.0)
     */
    public Map<String, Double> analyzeEngagementGrowth(List<Status> posts, int timeWindowHours) {
        if (posts == null || posts.isEmpty()) {
            return new HashMap<>();
        }
        
        Instant now = Instant.now();
        Instant windowStart = now.minusSeconds(timeWindowHours * 3600L);
        
        // Filtrar posts dentro da janela
        List<Status> recentPosts = posts.stream()
                .filter(post -> {
                    Status content = post.reblog != null ? post.reblog : post;
                    return content.createdAt != null && content.createdAt.isAfter(windowStart);
                })
                .collect(Collectors.toList());
        
        if (recentPosts.isEmpty()) {
            return new HashMap<>();
        }
        
        // Dividir em períodos e calcular engajamento médio por período
        int numPeriods = 4;
        long periodDuration = (timeWindowHours > 0) ? (timeWindowHours * 3600L / numPeriods) : 3600L;
        
        Map<Integer, List<Double>> engagementByPeriod = new HashMap<>();
        
        for (Status post : recentPosts) {
            Status content = post.reblog != null ? post.reblog : post;
            if (content.createdAt == null) continue;
            
            // Calcular engajamento (mesma fórmula do FeedEngine)
            double engagement = (content.favouritesCount * 1.0) + 
                               (content.reblogsCount * 2.5) + 
                               (content.repliesCount * 1.5);
            
            // Determinar período
            long secondsSinceStart = content.createdAt.getEpochSecond() - windowStart.getEpochSecond();
            int period = (int) (secondsSinceStart / periodDuration);
            period = Math.min(period, numPeriods - 1);
            
            engagementByPeriod.putIfAbsent(period, new ArrayList<>());
            engagementByPeriod.get(period).add(engagement);
        }
        
        // Calcular engajamento médio por período
        List<Double> avgEngagementByPeriod = new ArrayList<>();
        for (int i = 0; i < numPeriods; i++) {
            List<Double> engagements = engagementByPeriod.get(i);
            if (engagements == null || engagements.isEmpty()) {
                avgEngagementByPeriod.add(0.0);
            } else {
                double avg = engagements.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                avgEngagementByPeriod.add(avg);
            }
        }
        
        // Calcular score de crescimento de engajamento (preservando precisão double)
        double growthScore = calculateTrendScore(avgEngagementByPeriod);
        
        // Retornar score para todos os posts (simplificado - todos recebem o mesmo score baseado no crescimento geral)
        Map<String, Double> result = new HashMap<>();
        for (Status post : recentPosts) {
            result.put(post.id, growthScore);
        }
        
        return result;
    }
}

