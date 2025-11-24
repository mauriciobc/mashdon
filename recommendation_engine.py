#!/usr/bin/env python3
"""
Engine de recomendações que combina regras e comparação
"""

from typing import List, Dict, Any, Optional

from rule_based_recommendations import RuleBasedRecommender
from comparison_recommendations import ComparisonRecommender
from quality_based_recommendations import QualityBasedRecommender


class RecommendationEngine:
    """Engine que combina diferentes tipos de recomendações"""
    
    def __init__(self):
        """Inicializa o engine"""
        self.rule_based = RuleBasedRecommender()
        self.comparison = ComparisonRecommender()
        self.quality_based = QualityBasedRecommender()
    
    def generate_recommendations(self, recipe: Dict[str, Any],
                               all_recipes: List[Dict[str, Any]],
                               metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Gera recomendações combinando diferentes abordagens
        
        Args:
            recipe: Receita a ser analisada
            all_recipes: Lista de todas as receitas (para comparação)
            metrics: Métricas da receita
        
        Returns:
            Lista de recomendações ordenadas por prioridade
        """
        recommendations = []
        
        # 1. Recomendações baseadas em regras
        rule_recommendations = self.rule_based.generate_recommendations(recipe, metrics)
        recommendations.extend(rule_recommendations)
        
        # 2. Recomendações baseadas em métricas de qualidade (prioridade alta)
        quality_metrics = metrics.get('quality_metrics')
        if quality_metrics:
            quality_recommendations = self.quality_based.generate_recommendations(
                recipe, quality_metrics
            )
            recommendations.extend(quality_recommendations)
        
        # 3. Recomendações baseadas em comparação (se houver outras receitas)
        if len(all_recipes) > 1:
            similar_recipes = self.comparison.find_similar_recipes(recipe, all_recipes, top_n=3)
            comparison_recommendations = self.comparison.recommend_from_similar(
                recipe, similar_recipes, metrics
            )
            recommendations.extend(comparison_recommendations)
        
        # Remove duplicatas (mesmo tipo e mensagem)
        seen = set()
        unique_recommendations = []
        for rec in recommendations:
            key = (rec.get('type'), rec.get('message'))
            if key not in seen:
                seen.add(key)
                unique_recommendations.append(rec)
        
        # Ordena por prioridade
        priority_order = {'high': 0, 'medium': 1, 'low': 2}
        unique_recommendations.sort(key=lambda x: priority_order.get(x.get('priority', 'low'), 2))
        
        return unique_recommendations
    
    def format_recommendations(self, recommendations: List[Dict[str, Any]]) -> str:
        """
        Formata recomendações para exibição
        
        Args:
            recommendations: Lista de recomendações
        
        Returns:
            String formatada
        """
        if not recommendations:
            return "Nenhuma recomendação disponível."
        
        lines = []
        for i, rec in enumerate(recommendations, 1):
            priority = rec.get('priority', 'low')
            priority_icon = {'high': '🔴', 'medium': '🟡', 'low': '🟢'}.get(priority, '⚪')
            
            lines.append(f"\n{priority_icon} [{i}] {rec.get('message', 'Recomendação')}")
            
            suggestions = rec.get('suggestions', [])
            if suggestions:
                lines.append("   Sugestões:")
                for sug in suggestions:
                    action = sug.get('action', '')
                    if 'current' in sug and 'suggested' in sug:
                        lines.append(f"      - {action}: {sug['current']} → {sug['suggested']}")
                    elif 'suggested' in sug:
                        lines.append(f"      - {action}: {sug['suggested']}")
                    else:
                        lines.append(f"      - {action}")
            
            impact = rec.get('impact')
            if impact:
                lines.append(f"   Impacto: {impact}")
        
        return '\n'.join(lines)

