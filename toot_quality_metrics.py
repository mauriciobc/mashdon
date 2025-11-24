#!/usr/bin/env python3
"""
Sistema de métricas de qualidade para avaliar se Toots atendem aos critérios da receita
"""

from typing import List, Dict, Any, Optional
from datetime import datetime, timezone
from collections import defaultdict
import statistics
import re
import html


class TootQualityMetrics:
    """Calcula métricas de qualidade dos toots em relação aos critérios da receita"""
    
    def __init__(self, recipe: Dict[str, Any]):
        """
        Inicializa o avaliador de qualidade
        
        Args:
            recipe: Receita do Feed Chef
        """
        self.recipe = recipe
        self.pantry = recipe.get('pantry', {})
        self.diet = recipe.get('diet', {})
        self.kitchen = recipe.get('kitchen', {})
    
    def assess_toot_validity(self, toot: Dict[str, Any]) -> Dict[str, Any]:
        """
        Avalia se um toot é válido para os critérios da receita
        
        Args:
            toot: Toot (Status) do Mastodon
        
        Returns:
            Dicionário com avaliação de validade e scores
        """
        content_status = toot.get('reblog') or toot
        
        assessment = {
            'toot_id': toot.get('id'),
            'is_valid': True,
            'validation_score': 1.0,  # Score de 0-1
            'criteria_checks': {},
            'reasons': []
        }
        
        # 1. Verifica critérios do Pantry
        pantry_check = self._check_pantry_criteria(toot)
        assessment['criteria_checks']['pantry'] = pantry_check
        if not pantry_check['passes']:
            assessment['is_valid'] = False
            assessment['validation_score'] *= 0.5
            assessment['reasons'].append(f"Pantry: {pantry_check['reason']}")
        
        # 2. Verifica critérios do Diet
        diet_check = self._check_diet_criteria(toot)
        assessment['criteria_checks']['diet'] = diet_check
        if not diet_check['passes']:
            assessment['is_valid'] = False
            assessment['validation_score'] = 0.0
            assessment['reasons'].append(f"Diet: {diet_check['reason']}")
        
        # 3. Calcula score de qualidade (mesmo que Kitchen)
        quality_score = self._calculate_quality_score(toot)
        assessment['quality_score'] = quality_score
        
        # 4. Score de relevância (combina validação + qualidade)
        assessment['relevance_score'] = (
            assessment['validation_score'] * 0.4 +
            min(quality_score / 100.0, 1.0) * 0.6  # Normaliza quality_score
        )
        
        return assessment
    
    def _check_pantry_criteria(self, toot: Dict[str, Any]) -> Dict[str, Any]:
        """Verifica se toot atende critérios do Pantry"""
        content_status = toot.get('reblog') or toot
        scope = self.pantry.get('scope', 'federated')
        hashtags_include = self.pantry.get('hashtags_include', [])
        hashtags_exclude = self.pantry.get('hashtags_exclude', [])
        
        # Verifica hashtags incluídas
        if hashtags_include:
            toot_tags = [tag.get('name', '').lower() for tag in content_status.get('tags', [])]
            required_tags = [tag.lower().lstrip('#') for tag in hashtags_include]
            
            has_required_tag = any(req_tag in toot_tags for req_tag in required_tags)
            if not has_required_tag:
                return {
                    'passes': False,
                    'reason': f'Não contém hashtags requeridas: {hashtags_include}'
                }
        
        # Verifica hashtags excluídas
        if hashtags_exclude:
            toot_tags = [tag.get('name', '').lower() for tag in content_status.get('tags', [])]
            excluded_tags = [tag.lower().lstrip('#') for tag in hashtags_exclude]
            
            has_excluded_tag = any(exc_tag in toot_tags for exc_tag in excluded_tags)
            if has_excluded_tag:
                return {
                    'passes': False,
                    'reason': f'Contém hashtag excluída: {hashtags_exclude}'
                }
        
        return {'passes': True, 'reason': 'OK'}
    
    def _check_diet_criteria(self, toot: Dict[str, Any]) -> Dict[str, Any]:
        """Verifica se toot atende critérios do Diet (mesma lógica do RealDataProcessor)"""
        content_status = toot.get('reblog') or toot
        hard_filters = self.diet.get('hard_filters', {})
        keyword_blocklist = self.diet.get('keyword_blocklist', [])
        
        # Keyword blocklist
        if keyword_blocklist:
            content = (content_status.get('content') or '').lower()
            spoiler = (content_status.get('spoiler_text') or '').lower()
            
            content = self._strip_html(content)
            spoiler = self._strip_html(spoiler)
            
            for keyword in keyword_blocklist:
                keyword_lower = keyword.lower()
                if keyword_lower in content or keyword_lower in spoiler:
                    return {
                        'passes': False,
                        'reason': f'Contém palavra bloqueada: {keyword}'
                    }
        
        # Alt text check
        if hard_filters.get('must_have_alt_text', False):
            media_attachments = content_status.get('media_attachments', [])
            if media_attachments:
                for att in media_attachments:
                    description = att.get('description') or ''
                    if not description.strip():
                        return {
                            'passes': False,
                            'reason': 'Mídia sem alt text'
                        }
        
        # Sensitive media
        if hard_filters.get('no_sensitive_media', False):
            if content_status.get('sensitive', False):
                return {
                    'passes': False,
                    'reason': 'Mídia sensível'
                }
        
        # Min content length
        min_length = hard_filters.get('min_content_length', 0)
        if min_length > 0:
            text = self._get_stripped_text(content_status)
            if len(text) < min_length:
                return {
                    'passes': False,
                    'reason': f'Conteúdo muito curto (< {min_length} caracteres)'
                }
        
        return {'passes': True, 'reason': 'OK'}
    
    def _calculate_quality_score(self, toot: Dict[str, Any]) -> float:
        """Calcula score de qualidade (mesma fórmula do Kitchen)"""
        content = toot.get('reblog') or toot
        
        favourites = content.get('favourites_count', 0) or 0
        reblogs = content.get('reblogs_count', 0) or 0
        replies = content.get('replies_count', 0) or 0
        
        score = (favourites * 1.0) + (reblogs * 2.5) + (replies * 1.5)
        
        # Aplica modificadores de freshness se configurado
        modifiers = self.kitchen.get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'freshness' and mod.get('decay_minutes'):
                created_at = self._get_created_at(content)
                if created_at:
                    now = datetime.now(timezone.utc)
                    age_minutes = (now - created_at).total_seconds() / 60
                    decay = mod['decay_minutes']
                    factor = max(0, 1.0 - (age_minutes / decay))
                    score *= factor
        
        return score
    
    def _strip_html(self, html_text: str) -> str:
        """Remove tags HTML"""
        if not html_text:
            return ""
        text = html.unescape(html_text)
        text = re.sub(r'<[^>]+>', '', text)
        return text
    
    def _get_stripped_text(self, post: Dict[str, Any]) -> str:
        """Obtém texto do post sem HTML"""
        content = post.get('content') or ''
        return self._strip_html(content)
    
    def _get_created_at(self, post: Dict[str, Any]) -> Optional[datetime]:
        """Obtém data de criação do post"""
        created_at_str = post.get('created_at')
        if not created_at_str:
            return None
        
        try:
            if 'T' in created_at_str:
                dt_str = created_at_str.split('+')[0].split('Z')[0]
                return datetime.fromisoformat(dt_str).replace(tzinfo=timezone.utc)
        except (ValueError, AttributeError, TypeError):
            # Erro ao parsear data - retorna None silenciosamente
            # (não há sistema de logging nesta classe)
            pass
        except (KeyboardInterrupt, SystemExit):
            # Permite que exceções de sistema sejam propagadas
            raise
        
        return None
    
    def calculate_aggregate_metrics(self, toots: List[Dict[str, Any]]) -> Dict[str, Any]:
        """
        Calcula métricas agregadas para uma lista de toots
        
        Args:
            toots: Lista de toots processados
        
        Returns:
            Dicionário com métricas agregadas
        """
        if not toots:
            return {
                'total_toots': 0,
                'valid_toots': 0,
                'invalid_toots': 0,
                'validity_rate': 0.0,
                'avg_quality_score': 0.0,
                'avg_relevance_score': 0.0,
                'rejection_reasons': {},
                'quality_distribution': {}
            }
        
        assessments = [self.assess_toot_validity(toot) for toot in toots]
        
        valid_count = sum(1 for a in assessments if a['is_valid'])
        invalid_count = len(assessments) - valid_count
        
        # Coleta razões de rejeição
        rejection_reasons = defaultdict(int)
        for assessment in assessments:
            if not assessment['is_valid']:
                for reason in assessment['reasons']:
                    rejection_reasons[reason] += 1
        
        # Estatísticas de scores
        quality_scores = [a['quality_score'] for a in assessments]
        relevance_scores = [a['relevance_score'] for a in assessments]
        
        # Distribuição de qualidade
        quality_distribution = self._calculate_quality_distribution(quality_scores)
        
        return {
            'total_toots': len(toots),
            'valid_toots': valid_count,
            'invalid_toots': invalid_count,
            'validity_rate': valid_count / len(toots) * 100 if toots else 0.0,
            'avg_quality_score': statistics.mean(quality_scores) if quality_scores else 0.0,
            'median_quality_score': statistics.median(quality_scores) if quality_scores else 0.0,
            'avg_relevance_score': statistics.mean(relevance_scores) if relevance_scores else 0.0,
            'rejection_reasons': dict(rejection_reasons),
            'quality_distribution': quality_distribution,
            'quality_percentiles': self._calculate_percentiles(quality_scores),
            'relevance_percentiles': self._calculate_percentiles(relevance_scores)
        }
    
    def _calculate_quality_distribution(self, scores: List[float]) -> Dict[str, int]:
        """Calcula distribuição de qualidade em categorias"""
        if not scores:
            return {}
        
        max_score = max(scores) if scores else 1.0
        
        # Categorias: Baixa, Média, Alta, Muito Alta
        categories = {
            'low': 0,      # 0-25% do máximo
            'medium': 0,   # 25-50%
            'high': 0,     # 50-75%
            'very_high': 0 # 75-100%
        }
        
        for score in scores:
            percentile = (score / max_score) * 100 if max_score > 0 else 0
            if percentile < 25:
                categories['low'] += 1
            elif percentile < 50:
                categories['medium'] += 1
            elif percentile < 75:
                categories['high'] += 1
            else:
                categories['very_high'] += 1
        
        return categories
    
    def _calculate_percentiles(self, scores: List[float]) -> Dict[str, float]:
        """Calcula percentis dos scores"""
        if not scores:
            return {}
        
        sorted_scores = sorted(scores)
        n = len(sorted_scores)
        
        def get_percentile(p):
            index = int((p / 100.0) * n)
            return sorted_scores[min(index, n - 1)] if n > 0 else 0.0
        
        return {
            'p25': get_percentile(25),
            'p50': get_percentile(50),
            'p75': get_percentile(75),
            'p90': get_percentile(90),
            'p95': get_percentile(95)
        }
    
    def calculate_recipe_quality_score(self, aggregate_metrics: Dict[str, Any]) -> float:
        """
        Calcula score geral de qualidade da receita baseado nas métricas agregadas
        
        Args:
            aggregate_metrics: Métricas agregadas dos toots
        
        Returns:
            Score de 0-1 representando qualidade geral
        """
        if aggregate_metrics['total_toots'] == 0:
            return 0.0
        
        # Componentes do score
        validity_component = aggregate_metrics['validity_rate'] / 100.0  # 0-1
        
        # Normaliza quality_score (assume que scores podem variar muito)
        avg_quality = aggregate_metrics['avg_quality_score']
        # Normaliza assumindo que scores acima de 100 são muito bons
        quality_component = min(avg_quality / 100.0, 1.0)
        
        # Relevância já está normalizada
        relevance_component = aggregate_metrics['avg_relevance_score']
        
        # Score final: média ponderada
        # Validade é mais importante (40%), depois qualidade (35%), depois relevância (25%)
        overall_score = (
            validity_component * 0.4 +
            quality_component * 0.35 +
            relevance_component * 0.25
        )
        
        return round(overall_score, 3)

