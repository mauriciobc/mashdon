#!/usr/bin/env python3
"""
Sistema de valores padrão inteligentes para receitas do Feed Chef
Calcula valores ideais baseados em contexto sem adicionar complexidade ao usuário
"""

from typing import Dict, Any, Optional, List
from optimal_scope_defaults import OptimalScopeDefaults


class SmartDefaults:
    """Calcula valores padrão inteligentes baseados em contexto"""
    
    def __init__(self):
        """Inicializa com defaults ótimos por scope"""
        self.optimal_defaults = OptimalScopeDefaults()
    
    def calculate_optimal_heat_threshold(self, scope: str, hashtag_count: int = 0,
                                       historical_scores: Optional[List[float]] = None) -> int:
        """
        Calcula heat threshold ideal baseado em contexto
        
        Args:
            scope: Tipo de scope (home, local, federated, list)
            hashtag_count: Número de hashtags incluídas
            historical_scores: Scores históricos (opcional)
        
        Returns:
            Threshold ideal (40-85%)
        """
        # Usa configurações ótimas por scope como base
        optimal_config = self.optimal_defaults.get_optimal_config(scope, hashtag_count)
        base_threshold = optimal_config['settings']['heat_threshold']
        
        # Se temos dados históricos, ajusta baseado em percentis
        if historical_scores and len(historical_scores) > 10:
            sorted_scores = sorted(historical_scores)
            p75 = sorted_scores[int(len(sorted_scores) * 0.75)]
            if p75 > 20:  # Se há muitos posts de alta qualidade
                base_threshold += 5
            elif p75 < 5:  # Se há poucos posts de alta qualidade
                base_threshold -= 5
        
        # Limita entre 40-85%
        return min(max(base_threshold, 40), 85)
    
    def calculate_optimal_freshness_decay(self, scope: str, hashtag_count: int = 0,
                                         base_sort: str = 'score') -> Optional[int]:
        """
        Calcula freshness decay ideal
        
        Args:
            scope: Tipo de scope
            hashtag_count: Número de hashtags
            base_sort: Tipo de ordenação
        
        Returns:
            Decay em minutos (None se não aplicável)
        """
        # Usa configurações ótimas por scope como base
        optimal_config = self.optimal_defaults.get_optimal_config(scope, hashtag_count)
        
        # Se ordenação é cronológica, não precisa de freshness
        if base_sort == 'chronological':
            return None
        
        base_decay = optimal_config['settings']['freshness_decay']
        
        # Limita entre 2-24 horas
        return min(max(base_decay, 120), 1440)
    
    def suggest_recipe_defaults(self, pantry_config: Dict[str, Any],
                               user_preference: str = 'balanced') -> Dict[str, Any]:
        """
        Sugere configurações padrão completas para uma receita
        
        Args:
            pantry_config: Configuração do Pantry
            user_preference: 'more_posts', 'balanced', 'best_quality'
        
        Returns:
            Configuração sugerida completa
        """
        scope = pantry_config.get('scope', 'federated')
        hashtag_count = len(pantry_config.get('hashtags_include', []))
        
        # Calcula threshold baseado em preferência
        if user_preference == 'more_posts':
            heat_threshold = 40
            base_sort = 'chronological'
            freshness_decay = None
        elif user_preference == 'best_quality':
            heat_threshold = 80
            base_sort = 'score'
            freshness_decay = self.calculate_optimal_freshness_decay(scope, hashtag_count, 'score')
        else:  # balanced
            heat_threshold = self.calculate_optimal_heat_threshold(scope, hashtag_count)
            base_sort = 'score'
            freshness_decay = self.calculate_optimal_freshness_decay(scope, hashtag_count, 'score')
        
        # Configuração sugerida
        suggested = {
            'pantry': pantry_config,
            'diet': {
                'hard_filters': {
                    'must_have_alt_text': False,  # Não muito restritivo por padrão
                    'no_sensitive_media': False,
                    'min_content_length': 0
                },
                'keyword_blocklist': []
            },
            'kitchen': {
                'base_sort': base_sort,
                'modifiers': []
            }
        }
        
        # Adiciona heat threshold se não for cronológico
        if base_sort == 'score':
            suggested['kitchen']['modifiers'].append({
                'type': 'heat',
                'percentile_threshold': heat_threshold
            })
        
        # Adiciona freshness se aplicável
        if freshness_decay:
            suggested['kitchen']['modifiers'].append({
                'type': 'freshness',
                'decay_minutes': freshness_decay
            })
        
        return suggested
    
    def estimate_quality_score(self, recipe: Dict[str, Any]) -> Dict[str, Any]:
        """
        Estima score de qualidade esperado para uma receita
        
        Args:
            recipe: Receita completa
        
        Returns:
            Estimativa de qualidade
        """
        pantry = recipe.get('pantry', {})
        kitchen = recipe.get('kitchen', {})
        
        scope = pantry.get('scope', 'federated')
        hashtag_count = len(pantry.get('hashtags_include', []))
        
        # Calcula threshold atual
        heat_threshold = None
        for mod in kitchen.get('modifiers', []):
            if mod.get('type') == 'heat':
                heat_threshold = mod.get('percentile_threshold')
                break
        
        if heat_threshold is None:
            heat_threshold = 50  # Default
        
        # Estima distribuição baseada em threshold
        # Threshold mais alto = menos toots baixos
        low_quality_pct = max(100 - heat_threshold * 1.2, 30)  # Mínimo 30%
        high_quality_pct = max(heat_threshold * 0.15, 5)  # Mínimo 5%
        
        # Estima score geral
        estimated_score = (
            (100 - low_quality_pct) / 100 * 0.4 +  # Componente de validade
            high_quality_pct / 100 * 0.35 +        # Componente de qualidade
            0.5 * 0.25                              # Componente de relevância (estimado)
        )
        
        return {
            'estimated_score': min(estimated_score, 1.0),
            'estimated_low_quality_pct': low_quality_pct,
            'estimated_high_quality_pct': high_quality_pct,
            'confidence': 'medium'
        }

