#!/usr/bin/env python3
"""
Builder amigável ao usuário - esconde complexidade técnica
Traduz preferências simples em configurações técnicas otimizadas
"""

from typing import Dict, Any, Optional, List
from optimal_scope_defaults import OptimalScopeDefaults
from smart_defaults import SmartDefaults


class UserFriendlyBuilder:
    """
    Builder que traduz preferências simples do usuário em configurações técnicas
    """
    
    def __init__(self):
        self.optimal_defaults = OptimalScopeDefaults()
        self.smart_defaults = SmartDefaults()
    
    def create_recipe_from_preferences(self, 
                                      scope: str,
                                      topic: Optional[str] = None,
                                      hashtags: Optional[List[str]] = None,
                                      quality_preference: str = 'balanced',
                                      content_filters: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        """
        Cria receita baseada em preferências simples do usuário
        
        Args:
            scope: 'home', 'local', 'federated', 'list'
            topic: Tópico principal (ex: 'tech', 'art', 'news') - opcional
            hashtags: Lista de hashtags específicas - opcional
            quality_preference: 'more_posts', 'balanced', 'best_quality'
            content_filters: Filtros de conteúdo (ex: {'must_have_alt_text': True})
        
        Returns:
            Receita completa otimizada com explicação em linguagem natural
        """
        # Determina hashtags
        final_hashtags = hashtags or []
        if topic and not final_hashtags:
            # Se tiver tópico mas não hashtags, sugere hashtag baseada no tópico
            final_hashtags = [topic.lower()]
        
        hashtag_count = len(final_hashtags)
        
        # Obtém configuração ótima base
        optimal_config = self.optimal_defaults.get_optimal_config(scope, hashtag_count)
        base_recipe = optimal_config['recipe'].copy()
        
        # Ajusta baseado em preferência de qualidade
        self._apply_quality_preference(base_recipe, quality_preference, scope, hashtag_count)
        
        # Aplica filtros de conteúdo se fornecidos
        if content_filters:
            self._apply_content_filters(base_recipe, content_filters)
        
        # Adiciona hashtags
        if final_hashtags:
            base_recipe['pantry']['hashtags_include'] = final_hashtags
        
        # Gera explicação em linguagem natural
        explanation = self._generate_explanation(
            scope, final_hashtags, quality_preference, base_recipe, optimal_config
        )
        
        return {
            'recipe': base_recipe,
            'explanation': explanation,
            'expected_results': optimal_config['expected_metrics'],
            'recommendations': optimal_config.get('recommendations', [])
        }
    
    def _apply_quality_preference(self, recipe: Dict[str, Any], 
                                 preference: str, scope: str, hashtag_count: int):
        """Aplica preferência de qualidade ajustando configurações"""
        modifiers = recipe['kitchen']['modifiers']
        
        if preference == 'more_posts':
            # Remove heat threshold ou reduz muito
            for mod in modifiers[:]:
                if mod.get('type') == 'heat':
                    mod['percentile_threshold'] = 30  # Muito permissivo
                elif mod.get('type') == 'freshness':
                    # Freshness mais leve
                    mod['decay_minutes'] = min(mod.get('decay_minutes', 360) * 0.5, 360)
        
        elif preference == 'best_quality':
            # Aumenta threshold
            for mod in modifiers:
                if mod.get('type') == 'heat':
                    mod['percentile_threshold'] = min(mod.get('percentile_threshold', 50) + 15, 90)
        
        # 'balanced' usa valores ótimos padrão (já aplicados)
    
    def _apply_content_filters(self, recipe: Dict[str, Any], filters: Dict[str, Any]):
        """Aplica filtros de conteúdo"""
        diet = recipe.get('diet', {})
        hard_filters = diet.get('hard_filters', {})
        
        if 'must_have_alt_text' in filters:
            hard_filters['must_have_alt_text'] = filters['must_have_alt_text']
        
        if 'no_sensitive_media' in filters:
            hard_filters['no_sensitive_media'] = filters['no_sensitive_media']
        
        if 'block_keywords' in filters:
            diet['keyword_blocklist'] = filters['block_keywords']
    
    def _generate_explanation(self, scope: str, hashtags: List[str],
                            quality_preference: str, recipe: Dict[str, Any],
                            optimal_config: Dict[str, Any]) -> Dict[str, str]:
        """Gera explicação em linguagem natural"""
        
        scope_names = {
            'home': 'pessoas que você segue',
            'local': 'sua instância',
            'federated': 'toda a federação',
            'list': 'sua lista'
        }
        
        quality_descriptions = {
            'more_posts': 'mostrar mais posts (alguns podem ser de qualidade menor)',
            'balanced': 'balancear quantidade e qualidade',
            'best_quality': 'mostrar apenas os melhores posts (menos quantidade)'
        }
        
        # Descrição do que a receita faz
        source_desc = scope_names.get(scope, scope)
        if hashtags:
            hashtag_text = ', '.join(f'#{h}' for h in hashtags)
            what_it_does = f"Mostra posts de {source_desc} sobre {hashtag_text}"
        else:
            what_it_does = f"Mostra posts de {source_desc}"
        
        # Descrição de qualidade
        quality_desc = quality_descriptions.get(quality_preference, 'balanceado')
        
        # Descrição técnica simplificada
        heat_threshold = None
        freshness_decay = None
        for mod in recipe['kitchen']['modifiers']:
            if mod.get('type') == 'heat':
                heat_threshold = mod.get('percentile_threshold')
            elif mod.get('type') == 'freshness':
                freshness_decay = mod.get('decay_minutes')
        
        # Traduz threshold para linguagem natural
        if heat_threshold:
            if heat_threshold >= 75:
                threshold_desc = "muito seletivo - apenas os posts mais engajados"
            elif heat_threshold >= 60:
                threshold_desc = "seletivo - prioriza posts com bom engajamento"
            elif heat_threshold >= 45:
                threshold_desc = "balanceado - mistura posts populares e recentes"
            else:
                threshold_desc = "permissivo - mostra a maioria dos posts"
        else:
            threshold_desc = "mostra todos os posts em ordem cronológica"
        
        # Traduz freshness para linguagem natural
        if freshness_decay:
            hours = freshness_decay / 60
            if hours >= 20:
                freshness_desc = f"favorece posts de até {hours:.0f} horas atrás"
            elif hours >= 12:
                freshness_desc = f"favorece posts de até {hours:.0f} horas atrás"
            else:
                freshness_desc = f"favorece posts muito recentes (até {hours:.0f}h)"
        else:
            freshness_desc = "ordena por data (mais recentes primeiro)"
        
        # Métricas esperadas em linguagem natural
        metrics = optimal_config['expected_metrics']
        expected_posts = metrics.get('avg_posts_per_update', 0)
        expected_score = metrics.get('estimated_score', 0)
        
        if expected_posts < 10:
            volume_desc = "poucos posts por atualização"
        elif expected_posts < 25:
            volume_desc = "alguns posts por atualização"
        elif expected_posts < 40:
            volume_desc = "vários posts por atualização"
        else:
            volume_desc = "muitos posts por atualização"
        
        if expected_score >= 0.7:
            quality_level = "alta qualidade"
        elif expected_score >= 0.6:
            quality_level = "boa qualidade"
        elif expected_score >= 0.5:
            quality_level = "qualidade moderada"
        else:
            quality_level = "qualidade variável"
        
        return {
            'what_it_does': what_it_does,
            'quality_preference': quality_desc,
            'how_it_works': f"Esta receita é {threshold_desc}. {freshness_desc.capitalize()}.",
            'expected_results': f"Você verá {volume_desc} com {quality_level}.",
            'simple_summary': f"{what_it_does}. {quality_desc.capitalize()}. {threshold_desc.capitalize()}."
        }
    
    def explain_recipe_in_simple_terms(self, recipe: Dict[str, Any]) -> Dict[str, str]:
        """
        Explica uma receita existente em termos simples
        
        Args:
            recipe: Receita completa
        
        Returns:
            Explicação em linguagem natural
        """
        pantry = recipe.get('pantry', {})
        kitchen = recipe.get('kitchen', {})
        diet = recipe.get('diet', {})
        
        scope = pantry.get('scope', 'federated')
        hashtags = pantry.get('hashtags_include', [])
        
        # Determina preferência de qualidade baseada nas configurações
        heat_threshold = None
        for mod in kitchen.get('modifiers', []):
            if mod.get('type') == 'heat':
                heat_threshold = mod.get('percentile_threshold')
                break
        
        if heat_threshold is None or heat_threshold < 40:
            quality_pref = 'more_posts'
        elif heat_threshold > 70:
            quality_pref = 'best_quality'
        else:
            quality_pref = 'balanced'
        
        # Gera explicação
        return self._generate_explanation(
            scope, hashtags, quality_pref, recipe, 
            self.optimal_defaults.get_optimal_config(scope, len(hashtags))
        )
    
    def suggest_improvements_in_simple_terms(self, recipe: Dict[str, Any],
                                            quality_metrics: Optional[Dict[str, Any]] = None) -> List[Dict[str, str]]:
        """
        Sugere melhorias em linguagem simples
        
        Args:
            recipe: Receita atual
            quality_metrics: Métricas de qualidade (opcional)
        
        Returns:
            Lista de sugestões em linguagem natural
        """
        suggestions = []
        
        if not quality_metrics:
            return suggestions
        
        kitchen_metrics = quality_metrics.get('kitchen', {})
        distribution = kitchen_metrics.get('quality_distribution', {})
        total = kitchen_metrics.get('total_toots', 0)
        
        if total == 0:
            return suggestions
        
        low_pct = (distribution.get('low', 0) / total) * 100
        
        # Sugestão 1: Muitos posts de baixa qualidade
        if low_pct > 80:
            suggestions.append({
                'priority': 'high',
                'problem': f"{low_pct:.0f}% dos posts são de baixa qualidade",
                'solution': "Aumentar a seletividade para mostrar apenas posts mais engajados",
                'action': "Mudar preferência de 'Balanceado' para 'Melhor Qualidade'",
                'impact': "Reduziria posts de baixa qualidade para ~50%"
            })
        
        # Sugestão 2: Poucos posts
        if total < 5:
            suggestions.append({
                'priority': 'high',
                'problem': "Muito poucos posts sendo mostrados",
                'solution': "Reduzir a seletividade para mostrar mais conteúdo",
                'action': "Mudar preferência de 'Melhor Qualidade' para 'Balanceado'",
                'impact': "Aumentaria número de posts significativamente"
            })
        
        # Sugestão 3: Scores zerados
        avg_quality = kitchen_metrics.get('avg_quality_score', 0)
        if avg_quality == 0 and total > 0:
            suggestions.append({
                'priority': 'medium',
                'problem': "Posts muito recentes sem engajamento ainda",
                'solution': "Dar mais tempo para posts acumularem engajamento",
                'action': "A receita será ajustada automaticamente",
                'impact': "Permitirá que posts tenham tempo de receber likes/compartilhamentos"
            })
        
        return suggestions


# Funções helper para uso simples
def create_simple_recipe(scope: str, topic: Optional[str] = None,
                        quality: str = 'balanced') -> Dict[str, Any]:
    """
    Cria receita de forma super simples
    
    Args:
        scope: 'home', 'local', 'federated', 'list'
        topic: Tópico (ex: 'tech', 'art') - opcional
        quality: 'more_posts', 'balanced', 'best_quality'
    
    Returns:
        Receita com explicação
    """
    builder = UserFriendlyBuilder()
    return builder.create_recipe_from_preferences(
        scope=scope,
        topic=topic,
        quality_preference=quality
    )


def explain_recipe_simply(recipe: Dict[str, Any]) -> str:
    """
    Explica receita em uma frase simples
    
    Args:
        recipe: Receita completa
    
    Returns:
        Explicação em uma frase
    """
    builder = UserFriendlyBuilder()
    explanation = builder.explain_recipe_in_simple_terms(recipe)
    return explanation['simple_summary']

