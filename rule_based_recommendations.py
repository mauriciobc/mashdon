#!/usr/bin/env python3
"""
Recomendações baseadas em regras para receitas
"""

from typing import List, Dict, Any


class RuleBasedRecommender:
    """Gera recomendações baseadas em regras"""
    
    def generate_recommendations(self, recipe: Dict[str, Any], 
                                 metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Gera recomendações baseadas em regras
        
        Args:
            recipe: Receita a ser analisada
            metrics: Métricas da receita
        
        Returns:
            Lista de recomendações
        """
        recommendations = []
        
        # Analisa cada aspecto
        recommendations.extend(self._check_filter_rate(recipe, metrics))
        recommendations.extend(self._check_algorithm_aggressiveness(recipe, metrics))
        recommendations.extend(self._check_complexity(recipe, metrics))
        recommendations.extend(self._check_hashtags(recipe, metrics))
        recommendations.extend(self._check_alt_text_impact(recipe, metrics))
        recommendations.extend(self._check_heat_threshold(recipe, metrics))
        
        # Ordena por prioridade
        priority_order = {'high': 0, 'medium': 1, 'low': 2}
        recommendations.sort(key=lambda x: priority_order.get(x.get('priority', 'low'), 2))
        
        return recommendations
    
    def _check_filter_rate(self, recipe: Dict[str, Any], 
                          metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica taxa de filtragem"""
        recommendations = []
        
        simulation = metrics.get('simulation', {})
        estimated_rate = metrics.get('stages', {}).get('diet', {}).get('estimated_filter_rate', 0)
        actual_rate = simulation.get('diet_filter_rate', 0)
        
        filter_rate = actual_rate if actual_rate > 0 else estimated_rate * 100
        
        if filter_rate > 70:
            recommendations.append({
                'type': 'filter_relaxation',
                'priority': 'high',
                'message': f'Taxa de filtragem muito alta ({filter_rate:.1f}%)',
                'suggestions': self._suggest_filter_relaxation(recipe),
                'impact': 'Pode aumentar posts em ~30-50%'
            })
        elif filter_rate > 50:
            recommendations.append({
                'type': 'filter_relaxation',
                'priority': 'medium',
                'message': f'Taxa de filtragem alta ({filter_rate:.1f}%)',
                'suggestions': self._suggest_filter_relaxation(recipe),
                'impact': 'Pode aumentar posts em ~20-30%'
            })
        
        return recommendations
    
    def _check_algorithm_aggressiveness(self, recipe: Dict[str, Any],
                                       metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica agressividade do algoritmo"""
        recommendations = []
        
        aggressiveness = metrics.get('stages', {}).get('kitchen', {}).get('algorithm_aggressiveness', 0)
        
        if aggressiveness > 0.8:
            recommendations.append({
                'type': 'algorithm_tuning',
                'priority': 'high',
                'message': 'Algoritmo muito agressivo',
                'suggestions': [
                    {'action': 'add_freshness', 'decay_minutes': 360},
                    {'action': 'reduce_heat_threshold', 'suggested': 75}
                ],
                'impact': 'Pode mostrar mais conteúdo relevante'
            })
        elif aggressiveness < 0.2:
            recommendations.append({
                'type': 'algorithm_tuning',
                'priority': 'low',
                'message': 'Algoritmo muito conservador',
                'suggestions': [
                    {'action': 'increase_heat_threshold', 'suggested': 50},
                    {'action': 'remove_freshness_decay'}
                ],
                'impact': 'Pode melhorar relevância do conteúdo'
            })
        
        return recommendations
    
    def _check_complexity(self, recipe: Dict[str, Any],
                         metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica complexidade"""
        recommendations = []
        
        complexity = metrics.get('stages', {}).get('pantry', {}).get('complexity_score', 0)
        hashtags = recipe.get('pantry', {}).get('hashtags_include', [])
        
        if complexity > 2.5:
            recommendations.append({
                'type': 'complexity_reduction',
                'priority': 'medium',
                'message': 'Busca muito complexa',
                'suggestions': [
                    {'action': 'reduce_hashtags', 'current': len(hashtags), 'suggested': min(3, len(hashtags))},
                    {'action': 'simplify_scope', 'current': recipe.get('pantry', {}).get('scope')}
                ],
                'impact': 'Reduz chamadas API e melhora performance'
            })
        
        return recommendations
    
    def _check_hashtags(self, recipe: Dict[str, Any],
                       metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica configuração de hashtags"""
        recommendations = []
        
        pantry = recipe.get('pantry', {})
        scope = pantry.get('scope', '')
        hashtags = pantry.get('hashtags_include', [])
        
        if scope == 'federated' and not hashtags:
            recommendations.append({
                'type': 'hashtag_addition',
                'priority': 'medium',
                'message': 'Scope federado sem hashtags pode ser muito amplo',
                'suggestions': [
                    {'action': 'add_hashtags', 'suggested_count': 2}
                ],
                'impact': 'Melhora foco do feed'
            })
        
        return recommendations
    
    def _check_alt_text_impact(self, recipe: Dict[str, Any],
                              metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica impacto do filtro de alt text"""
        recommendations = []
        
        diet = recipe.get('diet', {})
        hard_filters = diet.get('hard_filters', {})
        
        if hard_filters.get('must_have_alt_text', False):
            estimated_rate = metrics.get('stages', {}).get('diet', {}).get('estimated_filter_rate', 0)
            
            if estimated_rate > 0.5:
                recommendations.append({
                    'type': 'accessibility_impact',
                    'priority': 'medium',
                    'message': 'Filtro de alt text está filtrando muitos posts',
                    'suggestions': [
                        {'action': 'keep_alt_text', 'note': 'Importante para acessibilidade'},
                        {'action': 'consider_relaxing', 'alternative': 'Relaxar apenas para posts sem mídia'}
                    ],
                    'impact': 'Mantém acessibilidade mas reduz filtragem'
                })
        
        return recommendations
    
    def _check_heat_threshold(self, recipe: Dict[str, Any],
                            metrics: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Verifica threshold de heat"""
        recommendations = []
        
        kitchen = recipe.get('kitchen', {})
        modifiers = kitchen.get('modifiers', [])
        
        heat_mod = None
        for mod in modifiers:
            if mod.get('type') == 'heat':
                heat_mod = mod
                break
        
        if heat_mod:
            threshold = heat_mod.get('percentile_threshold', 0)
            simulation = metrics.get('simulation', {})
            final_count = simulation.get('after_kitchen', 0)
            
            if threshold > 90 and final_count < 5:
                recommendations.append({
                    'type': 'heat_threshold',
                    'priority': 'high',
                    'message': f'Heat threshold muito alto ({threshold}%) resulta em poucos posts',
                    'suggestions': [
                        {'action': 'reduce_heat_threshold', 'current': threshold, 'suggested': 75}
                    ],
                    'impact': 'Aumenta posts visíveis mantendo relevância'
                })
        
        return recommendations
    
    def _suggest_filter_relaxation(self, recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Sugere como relaxar filtros"""
        suggestions = []
        diet = recipe.get('diet', {})
        hard_filters = diet.get('hard_filters', {})
        
        if hard_filters.get('must_have_alt_text', False):
            suggestions.append({
                'action': 'disable_filter',
                'filter': 'must_have_alt_text',
                'note': 'Considerar impacto na acessibilidade'
            })
        
        min_length = hard_filters.get('min_content_length', 0)
        if min_length > 20:
            suggestions.append({
                'action': 'reduce_min_length',
                'current': min_length,
                'suggested': max(10, min_length - 10)
            })
        
        keywords = diet.get('keyword_blocklist', [])
        if len(keywords) > 3:
            suggestions.append({
                'action': 'reduce_keywords',
                'current': len(keywords),
                'suggested': max(2, len(keywords) - 2)
            })
        
        return suggestions

