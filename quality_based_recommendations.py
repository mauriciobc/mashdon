#!/usr/bin/env python3
"""
Recomendações baseadas em métricas de qualidade reais dos toots
"""

from typing import List, Dict, Any, Optional


class QualityBasedRecommender:
    """Gera recomendações baseadas em métricas de qualidade dos toots"""
    
    def generate_recommendations(self, recipe: Dict[str, Any],
                                quality_metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Gera recomendações baseadas em métricas de qualidade
        
        Args:
            recipe: Receita do Feed Chef
            quality_metrics: Métricas de qualidade dos toots
        
        Returns:
            Lista de recomendações
        """
        recommendations = []
        
        if not quality_metrics:
            return recommendations
        
        kitchen_metrics = quality_metrics.get('kitchen', {})
        recipe_score = quality_metrics.get('recipe_quality_score', 0)
        
        # Analisa cada aspecto das métricas
        recommendations.extend(self._check_quality_distribution(kitchen_metrics, recipe))
        recommendations.extend(self._check_quality_scores(kitchen_metrics, recipe))
        recommendations.extend(self._check_freshness_impact(kitchen_metrics, recipe))
        recommendations.extend(self._check_heat_threshold_effectiveness(kitchen_metrics, recipe))
        recommendations.extend(self._check_validity_issues(kitchen_metrics, recipe))
        
        # Ordena por prioridade
        priority_order = {'high': 0, 'medium': 1, 'low': 2}
        recommendations.sort(key=lambda x: priority_order.get(x.get('priority', 'low'), 2))
        
        return recommendations
    
    def _check_quality_distribution(self, metrics: Dict[str, Any],
                                   recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica distribuição de qualidade"""
        recommendations = []
        
        distribution = metrics.get('quality_distribution', {})
        total = metrics.get('total_toots', 0)
        
        if total == 0:
            return recommendations
        
        low_pct = (distribution.get('low', 0) / total) * 100
        high_pct = ((distribution.get('high', 0) + distribution.get('very_high', 0)) / total) * 100
        
        # Se mais de 80% estão na categoria baixa
        if low_pct > 80:
            recommendations.append({
                'type': 'quality_distribution',
                'priority': 'high',
                'message': f'{low_pct:.1f}% dos toots estão na categoria "Baixa"',
                'suggestions': [
                    {'action': 'increase_heat_threshold', 'current': self._get_heat_threshold(recipe), 'suggested': 75},
                    {'action': 'add_freshness_decay', 'suggested_decay': 360, 'note': 'Favorece posts mais recentes com engajamento'},
                    {'action': 'review_hashtags', 'note': 'Hashtags podem estar muito amplas'}
                ],
                'impact': 'Pode melhorar qualidade média em ~30-40%'
            })
        elif low_pct > 60:
            recommendations.append({
                'type': 'quality_distribution',
                'priority': 'medium',
                'message': f'{low_pct:.1f}% dos toots estão na categoria "Baixa"',
                'suggestions': [
                    {'action': 'increase_heat_threshold', 'current': self._get_heat_threshold(recipe), 'suggested': 60}
                ],
                'impact': 'Pode melhorar qualidade média em ~20%'
            })
        
        # Se menos de 10% estão em alta/muito alta
        if high_pct < 10 and total > 20:
            recommendations.append({
                'type': 'quality_distribution',
                'priority': 'medium',
                'message': f'Apenas {high_pct:.1f}% dos toots estão em "Alta" ou "Muito Alta"',
                'suggestions': [
                    {'action': 'increase_heat_threshold', 'current': self._get_heat_threshold(recipe), 'suggested': 85},
                    {'action': 'narrow_scope', 'note': 'Considere usar scope mais específico ou adicionar hashtags'}
                ],
                'impact': 'Pode aumentar proporção de conteúdo de alta qualidade'
            })
        
        return recommendations
    
    def _check_quality_scores(self, metrics: Dict[str, Any],
                              recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica scores de qualidade"""
        recommendations = []
        
        avg_quality = metrics.get('avg_quality_score', 0)
        median_quality = metrics.get('median_quality_score', 0)
        recipe_score = metrics.get('recipe_quality_score', 0)
        
        # Se score médio muito baixo
        if avg_quality < 5 and median_quality < 3:
            # Verifica se é problema de freshness
            has_freshness = self._has_freshness_modifier(recipe)
            
            if has_freshness:
                recommendations.append({
                    'type': 'low_quality_scores',
                    'priority': 'high',
                    'message': f'Score médio muito baixo ({avg_quality:.2f}) - posts muito recentes sem engajamento',
                    'suggestions': [
                        {'action': 'adjust_freshness_decay', 'note': 'Aumentar decay_minutes para dar tempo de engajamento'},
                        {'action': 'reduce_freshness_impact', 'note': 'Freshness pode estar penalizando demais posts novos'},
                        {'action': 'consider_chronological', 'note': 'Para conteúdo muito recente, ordenação cronológica pode ser melhor'}
                    ],
                    'impact': 'Permite que posts tenham tempo de acumular engajamento'
                })
            else:
                recommendations.append({
                    'type': 'low_quality_scores',
                    'priority': 'high',
                    'message': f'Score médio muito baixo ({avg_quality:.2f})',
                    'suggestions': [
                        {'action': 'increase_heat_threshold', 'current': self._get_heat_threshold(recipe), 'suggested': 75},
                        {'action': 'add_hashtags', 'note': 'Hashtags mais específicas podem trazer conteúdo melhor'},
                        {'action': 'change_scope', 'current': recipe.get('pantry', {}).get('scope'), 'suggested': 'home'}
                    ],
                    'impact': 'Pode melhorar qualidade média significativamente'
                })
        
        # Se score da receita está baixo
        if recipe_score < 0.5:
            recommendations.append({
                'type': 'recipe_quality_score',
                'priority': 'high',
                'message': f'Score de qualidade da receita está baixo ({recipe_score:.3f}/1.0)',
                'suggestions': [
                    {'action': 'review_all_criteria', 'note': 'Revisar critérios do Pantry, Diet e Kitchen'},
                    {'action': 'test_different_configs', 'note': 'Testar diferentes combinações de configurações'}
                ],
                'impact': 'Melhorias podem aumentar score para > 0.7'
            })
        
        return recommendations
    
    def _check_freshness_impact(self, metrics: Dict[str, Any],
                               recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica impacto do freshness decay"""
        recommendations = []
        
        avg_quality = metrics.get('avg_quality_score', 0)
        has_freshness = self._has_freshness_modifier(recipe)
        freshness_decay = self._get_freshness_decay(recipe)
        
        # Se tem freshness e scores estão zerados
        if has_freshness and avg_quality == 0:
            recommendations.append({
                'type': 'freshness_impact',
                'priority': 'high',
                'message': 'Freshness decay está zerando scores de posts muito recentes',
                'suggestions': [
                    {'action': 'increase_decay_minutes', 'current': freshness_decay, 'suggested': freshness_decay * 2},
                    {'action': 'remove_freshness', 'note': 'Para conteúdo muito recente, considerar remover freshness'},
                    {'action': 'use_chronological', 'note': 'Ordenação cronológica pode ser melhor para conteúdo novo'}
                ],
                'impact': 'Permite que posts novos tenham scores não-zero'
            })
        
        # Se não tem freshness mas scores são baixos
        elif not has_freshness and avg_quality < 10:
            recommendations.append({
                'type': 'freshness_impact',
                'priority': 'low',
                'message': 'Considere adicionar freshness decay para favorecer conteúdo recente',
                'suggestions': [
                    {'action': 'add_freshness_decay', 'suggested_decay': 720, 'note': '12 horas de decay'}
                ],
                'impact': 'Favorece conteúdo mais recente'
            })
        
        return recommendations
    
    def _check_heat_threshold_effectiveness(self, metrics: Dict[str, Any],
                                          recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica efetividade do heat threshold"""
        recommendations = []
        
        heat_threshold = self._get_heat_threshold(recipe)
        distribution = metrics.get('quality_distribution', {})
        total = metrics.get('total_toots', 0)
        high_quality = distribution.get('high', 0) + distribution.get('very_high', 0)
        
        if total == 0:
            return recommendations
        
        high_pct = (high_quality / total) * 100
        
        # Se heat threshold está baixo mas há poucos posts de alta qualidade
        if heat_threshold and heat_threshold < 60 and high_pct < 15:
            recommendations.append({
                'type': 'heat_threshold',
                'priority': 'medium',
                'message': f'Heat threshold de {heat_threshold}% resulta em apenas {high_pct:.1f}% de posts de alta qualidade',
                'suggestions': [
                    {'action': 'increase_heat_threshold', 'current': heat_threshold, 'suggested': 75},
                    {'action': 'test_threshold_85', 'note': 'Testar threshold de 85% para ver impacto'}
                ],
                'impact': f'Pode aumentar proporção de alta qualidade para ~{min(high_pct * 2, 30):.0f}%'
            })
        
        # Se heat threshold está muito alto e poucos posts
        if heat_threshold and heat_threshold > 85 and total < 10:
            recommendations.append({
                'type': 'heat_threshold',
                'priority': 'high',
                'message': f'Heat threshold muito alto ({heat_threshold}%) resulta em apenas {total} posts',
                'suggestions': [
                    {'action': 'reduce_heat_threshold', 'current': heat_threshold, 'suggested': 70},
                    {'action': 'widen_scope', 'note': 'Ampliar scope ou adicionar hashtags para mais posts'}
                ],
                'impact': 'Pode aumentar número de posts mantendo qualidade'
            })
        
        return recommendations
    
    def _check_validity_issues(self, metrics: Dict[str, Any],
                              recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica problemas de validade"""
        recommendations = []
        
        validity_rate = metrics.get('validity_rate', 100)
        rejection_reasons = metrics.get('rejection_reasons', {})
        
        # Se taxa de validade está baixa
        if validity_rate < 90:
            recommendations.append({
                'type': 'validity_issues',
                'priority': 'high',
                'message': f'Apenas {validity_rate:.1f}% dos toots são válidos',
                'suggestions': self._suggest_validity_fixes(rejection_reasons, recipe),
                'impact': 'Ajustar critérios pode aumentar toots válidos significativamente'
            })
        
        return recommendations
    
    def _suggest_validity_fixes(self, rejection_reasons: Dict[str, int],
                               recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Sugere correções para problemas de validade"""
        suggestions = []
        
        for reason, count in rejection_reasons.items():
            if 'hashtag' in reason.lower():
                suggestions.append({
                    'action': 'review_hashtags',
                    'note': f'{count} toots rejeitados por hashtags - revisar critérios'
                })
            elif 'alt text' in reason.lower():
                suggestions.append({
                    'action': 'consider_relaxing_alt_text',
                    'note': f'{count} toots rejeitados por falta de alt text - considerar flexibilizar'
                })
            elif 'keyword' in reason.lower():
                suggestions.append({
                    'action': 'review_keywords',
                    'note': f'{count} toots rejeitados por keywords - verificar se estão muito restritivas'
                })
        
        return suggestions
    
    def _get_heat_threshold(self, recipe: Dict[str, Any]) -> Optional[int]:
        """Obtém heat threshold da receita"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'heat':
                return mod.get('percentile_threshold')
        return None
    
    def _has_freshness_modifier(self, recipe: Dict[str, Any]) -> bool:
        """Verifica se receita tem modificador de freshness"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        return any(m.get('type') == 'freshness' for m in modifiers)
    
    def _get_freshness_decay(self, recipe: Dict[str, Any]) -> Optional[int]:
        """Obtém decay de freshness"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'freshness':
                return mod.get('decay_minutes')
        return None

