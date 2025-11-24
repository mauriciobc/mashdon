#!/usr/bin/env python3
"""
Configurações padrão ótimas para cada tipo de scope do Feed Chef
Baseado em análise de métricas de qualidade e características de cada scope
"""

from typing import Dict, Any, Optional


class OptimalScopeDefaults:
    """Define configurações ótimas pré-definidas para cada scope"""
    
    # Configurações ótimas para cada scope
    SCOPE_CONFIGS = {
        'home': {
            'description': 'Timeline pessoal - posts de pessoas que você segue',
            'characteristics': {
                'post_volume': 'low',      # Poucos posts
                'quality_variance': 'medium',  # Qualidade varia
                'engagement_time': 'fast',  # Engajamento rápido
                'freshness_importance': 'high'  # Posts recentes são mais relevantes
            },
            'optimal_settings': {
                'heat_threshold': 40,  # Mais permissivo (poucos posts)
                'freshness_decay': 480,  # 8 horas (engajamento rápido)
                'base_sort': 'score',  # Score funciona bem
                'suggest_freshness': True,
                'suggest_heat': True
            },
            'diet_defaults': {
                'must_have_alt_text': False,  # Menos restritivo
                'no_sensitive_media': False,
                'min_content_length': 0
            },
            'expected_metrics': {
                'avg_posts_per_update': 10,
                'low_quality_pct': 40,
                'high_quality_pct': 15,
                'estimated_score': 0.65
            }
        },
        
        'local': {
            'description': 'Timeline local - posts da sua instância',
            'characteristics': {
                'post_volume': 'medium',
                'quality_variance': 'medium',
                'engagement_time': 'medium',
                'freshness_importance': 'medium'
            },
            'optimal_settings': {
                'heat_threshold': 55,  # Médio
                'freshness_decay': 720,  # 12 horas
                'base_sort': 'score',
                'suggest_freshness': True,
                'suggest_heat': True
            },
            'diet_defaults': {
                'must_have_alt_text': False,
                'no_sensitive_media': False,
                'min_content_length': 0
            },
            'expected_metrics': {
                'avg_posts_per_update': 25,
                'low_quality_pct': 50,
                'high_quality_pct': 12,
                'estimated_score': 0.60
            }
        },
        
        'federated': {
            'description': 'Timeline federada - posts de toda a federação',
            'characteristics': {
                'post_volume': 'high',  # Muitos posts
                'quality_variance': 'high',  # Muita variação
                'engagement_time': 'slow',  # Engajamento mais lento
                'freshness_importance': 'low'  # Menos crítico
            },
            'optimal_settings': {
                'heat_threshold': 70,  # Mais alto (muitos posts, precisa filtrar)
                'freshness_decay': 1440,  # 24 horas (engajamento mais lento)
                'base_sort': 'score',
                'suggest_freshness': True,
                'suggest_heat': True
            },
            'diet_defaults': {
                'must_have_alt_text': False,
                'no_sensitive_media': False,
                'min_content_length': 0
            },
            'expected_metrics': {
                'avg_posts_per_update': 50,
                'low_quality_pct': 30,  # Com threshold alto, menos baixos
                'high_quality_pct': 20,
                'estimated_score': 0.70
            },
            'recommendations': [
                'Considere adicionar hashtags para focar o conteúdo',
                'Heat threshold alto é recomendado devido ao volume',
                'Freshness decay maior permite que posts acumulem engajamento'
            ]
        },
        
        'list': {
            'description': 'Timeline de lista - posts de uma lista específica',
            'characteristics': {
                'post_volume': 'low',  # Poucos posts (lista curatada)
                'quality_variance': 'low',  # Qualidade mais consistente
                'engagement_time': 'medium',
                'freshness_importance': 'medium'
            },
            'optimal_settings': {
                'heat_threshold': 45,  # Mais permissivo (lista já é curatada)
                'freshness_decay': 600,  # 10 horas
                'base_sort': 'score',
                'suggest_freshness': True,
                'suggest_heat': False  # Menos crítico para listas
            },
            'diet_defaults': {
                'must_have_alt_text': False,
                'no_sensitive_media': False,
                'min_content_length': 0
            },
            'expected_metrics': {
                'avg_posts_per_update': 15,
                'low_quality_pct': 45,
                'high_quality_pct': 18,  # Listas curatadas têm melhor qualidade
                'estimated_score': 0.68
            }
        }
    }
    
    def get_optimal_config(self, scope: str, hashtag_count: int = 0,
                          list_id: Optional[str] = None) -> Dict[str, Any]:
        """
        Retorna configuração ótima para um scope
        
        Args:
            scope: Tipo de scope (home, local, federated, list)
            hashtag_count: Número de hashtags incluídas (ajusta configurações)
            list_id: ID da lista (se scope == 'list')
        
        Returns:
            Configuração completa otimizada
        """
        if scope not in self.SCOPE_CONFIGS:
            scope = 'federated'  # Fallback
        
        base_config = self.SCOPE_CONFIGS[scope].copy()
        optimal_settings = base_config['optimal_settings'].copy()
        
        # Ajusta baseado em hashtags
        if hashtag_count > 0:
            # Hashtags = mais foco = pode aumentar threshold
            optimal_settings['heat_threshold'] = min(
                optimal_settings['heat_threshold'] + (hashtag_count * 5),
                85
            )
            # Hashtags específicas = decay maior (mais tempo para engajamento)
            optimal_settings['freshness_decay'] = min(
                optimal_settings['freshness_decay'] + (hashtag_count * 120),
                1440
            )
        
        # Constrói receita completa
        recipe = {
            'pantry': {
                'scope': scope,
                'hashtags_include': [],
                'hashtags_exclude': []
            },
            'diet': {
                'hard_filters': base_config['diet_defaults'].copy(),
                'keyword_blocklist': []
            },
            'kitchen': {
                'base_sort': optimal_settings['base_sort'],
                'modifiers': []
            }
        }
        
        # Adiciona lista se aplicável
        if scope == 'list' and list_id:
            recipe['pantry']['list_id'] = list_id
        
        # Adiciona modificadores
        if optimal_settings['suggest_heat']:
            recipe['kitchen']['modifiers'].append({
                'type': 'heat',
                'percentile_threshold': optimal_settings['heat_threshold']
            })
        
        if optimal_settings['suggest_freshness']:
            recipe['kitchen']['modifiers'].append({
                'type': 'freshness',
                'decay_minutes': optimal_settings['freshness_decay']
            })
        
        return {
            'recipe': recipe,
            'settings': optimal_settings,
            'expected_metrics': base_config['expected_metrics'],
            'description': base_config['description'],
            'characteristics': base_config['characteristics'],
            'recommendations': base_config.get('recommendations', [])
        }
    
    def get_scope_info(self, scope: str) -> Dict[str, Any]:
        """
        Retorna informações sobre um scope
        
        Args:
            scope: Tipo de scope
        
        Returns:
            Informações do scope
        """
        if scope not in self.SCOPE_CONFIGS:
            return {}
        
        config = self.SCOPE_CONFIGS[scope]
        return {
            'description': config['description'],
            'characteristics': config['characteristics'],
            'optimal_settings': config['optimal_settings'],
            'expected_metrics': config['expected_metrics'],
            'recommendations': config.get('recommendations', [])
        }
    
    def compare_scopes(self) -> Dict[str, Any]:
        """
        Compara configurações de todos os scopes
        
        Returns:
            Comparação formatada
        """
        comparison = {}
        
        for scope, config in self.SCOPE_CONFIGS.items():
            comparison[scope] = {
                'heat_threshold': config['optimal_settings']['heat_threshold'],
                'freshness_decay': config['optimal_settings']['freshness_decay'],
                'expected_score': config['expected_metrics']['estimated_score'],
                'expected_low_quality_pct': config['expected_metrics']['low_quality_pct'],
                'expected_high_quality_pct': config['expected_metrics']['high_quality_pct']
            }
        
        return comparison
    
    def get_recommended_hashtag_count(self, scope: str) -> int:
        """
        Retorna número recomendado de hashtags para um scope
        
        Args:
            scope: Tipo de scope
        
        Returns:
            Número recomendado de hashtags
        """
        recommendations = {
            'home': 0,      # Home já é focado (pessoas que você segue)
            'local': 1,     # 1 hashtag pode ajudar a focar
            'federated': 2, # 2-3 hashtags recomendadas para focar
            'list': 0       # Lista já é curatada
        }
        
        return recommendations.get(scope, 2)
    
    def should_use_hashtags(self, scope: str) -> bool:
        """
        Determina se hashtags são recomendadas para um scope
        
        Args:
            scope: Tipo de scope
        
        Returns:
            True se hashtags são recomendadas
        """
        return scope in ['local', 'federated']


# Instância global para fácil acesso
optimal_defaults = OptimalScopeDefaults()


def get_optimal_recipe_for_scope(scope: str, hashtag_count: int = 0,
                                list_id: Optional[str] = None) -> Dict[str, Any]:
    """
    Função helper para obter receita ótima para um scope
    
    Args:
        scope: Tipo de scope
        hashtag_count: Número de hashtags
        list_id: ID da lista (se aplicável)
    
    Returns:
        Configuração completa otimizada
    """
    return optimal_defaults.get_optimal_config(scope, hashtag_count, list_id)

