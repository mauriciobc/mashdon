#!/usr/bin/env python3
"""
Sistema de fallback automático para receitas
Ajusta configurações automaticamente se resultados são ruins
"""

from typing import Dict, Any, Optional, List


class AutoFallback:
    """Aplica fallbacks automáticos quando resultados são ruins"""
    
    def check_and_apply_fallbacks(self, recipe: Dict[str, Any],
                                 result_stats: Dict[str, Any],
                                 quality_metrics: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        """
        Verifica se fallbacks são necessários e aplica
        
        Args:
            recipe: Receita atual
            result_stats: Estatísticas do processamento
            quality_metrics: Métricas de qualidade (opcional)
        
        Returns:
            Dicionário com fallbacks aplicados
        """
        fallbacks_applied = []
        
        # Fallback 1: Poucos posts (heat threshold muito alto)
        if result_stats.get('kitchen_count', 0) < 5:
            fallback = self._reduce_heat_threshold(recipe)
            if fallback:
                fallbacks_applied.append(fallback)
        
        # Fallback 2: Scores zerados (freshness muito agressivo)
        if quality_metrics:
            kitchen_metrics = quality_metrics.get('kitchen', {})
            avg_quality = kitchen_metrics.get('avg_quality_score', 0)
            if avg_quality == 0 and result_stats.get('kitchen_count', 0) > 0:
                fallback = self._adjust_freshness_decay(recipe)
                if fallback:
                    fallbacks_applied.append(fallback)
        
        # Fallback 3: Muitos toots de baixa qualidade
        if quality_metrics:
            kitchen_metrics = quality_metrics.get('kitchen', {})
            distribution = kitchen_metrics.get('quality_distribution', {})
            total = kitchen_metrics.get('total_toots', 0)
            
            if total > 0:
                low_pct = (distribution.get('low', 0) / total) * 100
                if low_pct > 85:  # Mais de 85% baixos
                    fallback = self._increase_heat_threshold(recipe)
                    if fallback:
                        fallbacks_applied.append(fallback)
        
        return {
            'applied': len(fallbacks_applied) > 0,
            'fallbacks': fallbacks_applied,
            'recipe_updated': recipe
        }
    
    def _reduce_heat_threshold(self, recipe: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        """Reduz heat threshold se muito alto"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        
        for mod in modifiers:
            if mod.get('type') == 'heat':
                original = mod.get('percentile_threshold', 50)
                if original > 60:  # Só reduz se estiver alto
                    new_threshold = max(original - 15, 40)
                    mod['percentile_threshold'] = new_threshold
                    return {
                        'type': 'reduce_heat_threshold',
                        'original': original,
                        'new': new_threshold,
                        'reason': 'Poucos posts retornados',
                        'message': f'Heat threshold reduzido de {original}% para {new_threshold}% para mostrar mais conteúdo'
                    }
        return None
    
    def _increase_heat_threshold(self, recipe: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        """Aumenta heat threshold se muitos toots baixos"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        
        for mod in modifiers:
            if mod.get('type') == 'heat':
                original = mod.get('percentile_threshold', 50)
                if original < 75:  # Só aumenta se estiver baixo
                    new_threshold = min(original + 15, 85)
                    mod['percentile_threshold'] = new_threshold
                    return {
                        'type': 'increase_heat_threshold',
                        'original': original,
                        'new': new_threshold,
                        'reason': 'Muitos toots de baixa qualidade',
                        'message': f'Heat threshold aumentado de {original}% para {new_threshold}% para melhorar qualidade'
                    }
        return None
    
    def _adjust_freshness_decay(self, recipe: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        """Ajusta freshness decay se scores zerados"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        
        for mod in modifiers:
            if mod.get('type') == 'freshness':
                original = mod.get('decay_minutes', 360)
                # Aumenta decay (dá mais tempo para engajamento)
                new_decay = min(original * 2, 1440)  # Máximo 24 horas
                mod['decay_minutes'] = new_decay
                return {
                    'type': 'increase_freshness_decay',
                    'original': original,
                    'new': new_decay,
                    'reason': 'Scores zerados - posts muito recentes',
                    'message': f'Freshness decay aumentado de {original}min para {new_decay}min para permitir engajamento'
                }
        
        # Se não tem freshness mas scores são zero, considera mudar para cronológico
        base_sort = recipe.get('kitchen', {}).get('base_sort', 'score')
        if base_sort == 'score':
            recipe['kitchen']['base_sort'] = 'chronological'
            return {
                'type': 'switch_to_chronological',
                'reason': 'Scores zerados - mudando para ordenação cronológica',
                'message': 'Ordenação mudada para cronológica para posts muito recentes'
            }
        
        return None
    
    def should_apply_fallback(self, result_stats: Dict[str, Any],
                            quality_metrics: Optional[Dict[str, Any]] = None) -> bool:
        """
        Determina se fallback deve ser aplicado
        
        Args:
            result_stats: Estatísticas do processamento
            quality_metrics: Métricas de qualidade
        
        Returns:
            True se fallback deve ser aplicado
        """
        # Poucos posts
        if result_stats.get('kitchen_count', 0) < 5:
            return True
        
        # Scores zerados
        if quality_metrics:
            kitchen_metrics = quality_metrics.get('kitchen', {})
            avg_quality = kitchen_metrics.get('avg_quality_score', 0)
            if avg_quality == 0 and result_stats.get('kitchen_count', 0) > 0:
                return True
        
        # Muitos toots baixos
        if quality_metrics:
            kitchen_metrics = quality_metrics.get('kitchen', {})
            distribution = kitchen_metrics.get('quality_distribution', {})
            total = kitchen_metrics.get('total_toots', 0)
            
            if total > 0:
                low_pct = (distribution.get('low', 0) / total) * 100
                if low_pct > 85:
                    return True
        
        return False

