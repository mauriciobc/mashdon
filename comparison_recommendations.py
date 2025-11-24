#!/usr/bin/env python3
"""
Recomendações baseadas em comparação com outras receitas
"""

from typing import List, Dict, Any
import math


class ComparisonRecommender:
    """Gera recomendações baseadas em comparação com outras receitas"""
    
    def find_similar_recipes(self, recipe: Dict[str, Any], 
                            all_recipes: List[Dict[str, Any]],
                            top_n: int = 3) -> List[Dict[str, Any]]:
        """
        Encontra receitas similares
        
        Args:
            recipe: Receita de referência
            all_recipes: Lista de todas as receitas
            top_n: Número de receitas similares para retornar
        
        Returns:
            Lista de receitas similares com scores de similaridade
        """
        similarities = []
        
        for other_recipe in all_recipes:
            if other_recipe.get('id') == recipe.get('id'):
                continue  # Pula a própria receita
            
            similarity = self._calculate_similarity(recipe, other_recipe)
            similarities.append({
                'recipe': other_recipe,
                'similarity': similarity
            })
        
        # Ordena por similaridade
        similarities.sort(key=lambda x: x['similarity'], reverse=True)
        
        return similarities[:top_n]
    
    def _calculate_similarity(self, recipe1: Dict[str, Any], 
                             recipe2: Dict[str, Any]) -> float:
        """
        Calcula similaridade entre duas receitas usando distância euclidiana
        
        Args:
            recipe1: Primeira receita
            recipe2: Segunda receita
        
        Returns:
            Score de similaridade (0-1, onde 1 é idêntico)
        """
        pantry1 = recipe1.get('pantry', {})
        pantry2 = recipe2.get('pantry', {})
        diet1 = recipe1.get('diet', {})
        diet2 = recipe2.get('diet', {})
        kitchen1 = recipe1.get('kitchen', {})
        kitchen2 = recipe2.get('kitchen', {})
        
        # Normaliza scope (home=0, local=1, federated=2)
        scope_map = {'home': 0, 'local': 1, 'federated': 2, 'list': 1.5}
        scope1 = scope_map.get(pantry1.get('scope', 'federated'), 2)
        scope2 = scope_map.get(pantry2.get('scope', 'federated'), 2)
        
        # Features para comparação
        features1 = [
            scope1,
            len(pantry1.get('hashtags_include', [])),
            diet1.get('hard_filters', {}).get('must_have_alt_text', False) and 1 or 0,
            len(diet1.get('keyword_blocklist', [])),
            kitchen1.get('base_sort', 'score') == 'score' and 1 or 0,
        ]
        
        features2 = [
            scope2,
            len(pantry2.get('hashtags_include', [])),
            diet2.get('hard_filters', {}).get('must_have_alt_text', False) and 1 or 0,
            len(diet2.get('keyword_blocklist', [])),
            kitchen2.get('base_sort', 'score') == 'score' and 1 or 0,
        ]
        
        # Distância euclidiana
        distance = math.sqrt(sum((a - b) ** 2 for a, b in zip(features1, features2)))
        
        # Normaliza para 0-1 (similaridade = 1 / (1 + distance))
        similarity = 1 / (1 + distance)
        
        return similarity
    
    def recommend_from_similar(self, recipe: Dict[str, Any],
                              similar_recipes: List[Dict[str, Any]],
                              metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Gera recomendações baseadas em receitas similares
        
        Args:
            recipe: Receita atual
            similar_recipes: Lista de receitas similares (com similarity score)
            metrics: Métricas da receita atual
        
        Returns:
            Lista de recomendações
        """
        recommendations = []
        
        if not similar_recipes:
            return recommendations
        
        # Analisa padrões das receitas similares
        similar_has_heat = 0
        similar_has_freshness = 0
        similar_avg_score = 0
        similar_has_alt_text = 0
        
        for sim_data in similar_recipes:
            sim_recipe = sim_data['recipe']
            sim_kitchen = sim_recipe.get('kitchen', {})
            sim_diet = sim_recipe.get('diet', {})
            
            modifiers = sim_kitchen.get('modifiers', [])
            for mod in modifiers:
                if mod.get('type') == 'heat':
                    similar_has_heat += 1
                elif mod.get('type') == 'freshness':
                    similar_has_freshness += 1
            
            if sim_diet.get('hard_filters', {}).get('must_have_alt_text', False):
                similar_has_alt_text += 1
        
        total_similar = len(similar_recipes)
        
        # Recomendações baseadas em padrões
        current_kitchen = recipe.get('kitchen', {})
        current_modifiers = current_kitchen.get('modifiers', [])
        has_heat = any(m.get('type') == 'heat' for m in current_modifiers)
        has_freshness = any(m.get('type') == 'freshness' for m in current_modifiers)
        
        if similar_has_heat > total_similar * 0.5 and not has_heat:
            recommendations.append({
                'type': 'similar_pattern',
                'priority': 'medium',
                'message': f'{similar_has_heat}/{total_similar} receitas similares usam heat threshold',
                'suggestions': [
                    {'action': 'add_heat_modifier', 'suggested_threshold': 50}
                ],
                'impact': 'Pode melhorar relevância do conteúdo'
            })
        
        if similar_has_freshness > total_similar * 0.5 and not has_freshness:
            recommendations.append({
                'type': 'similar_pattern',
                'priority': 'low',
                'message': f'{similar_has_freshness}/{total_similar} receitas similares usam freshness decay',
                'suggestions': [
                    {'action': 'add_freshness_modifier', 'suggested_decay': 360}
                ],
                'impact': 'Favorece conteúdo mais recente'
            })
        
        # Compara scores
        current_score = metrics.get('overall_score', {}).get('overall', 0)
        if current_score < 0.3 and total_similar > 0:
            recommendations.append({
                'type': 'score_comparison',
                'priority': 'low',
                'message': 'Receitas similares podem ter configurações mais eficazes',
                'suggestions': [
                    {'action': 'review_similar', 'count': total_similar}
                ],
                'impact': 'Aprender com receitas similares'
            })
        
        return recommendations
    
    def cluster_recipes(self, recipes: List[Dict[str, Any]], 
                       n_clusters: int = 3) -> Dict[int, List[Dict[str, Any]]]:
        """
        Agrupa receitas por similaridade (clustering simples)
        
        Args:
            recipes: Lista de receitas
            n_clusters: Número de clusters desejado
        
        Returns:
            Dicionário com clusters (cluster_id -> lista de receitas)
        """
        # Implementação simples de k-means básico
        if len(recipes) <= n_clusters:
            return {i: [r] for i, r in enumerate(recipes)}
        
        # Usa primeira receita de cada cluster como centroide inicial
        clusters = {i: [] for i in range(n_clusters)}
        centroids = recipes[:n_clusters]
        
        # Atribui receitas aos clusters mais próximos
        for recipe in recipes:
            min_distance = float('inf')
            closest_cluster = 0
            
            for i, centroid in enumerate(centroids):
                distance = 1 - self._calculate_similarity(recipe, centroid)
                if distance < min_distance:
                    min_distance = distance
                    closest_cluster = i
            
            clusters[closest_cluster].append(recipe)
        
        return clusters

