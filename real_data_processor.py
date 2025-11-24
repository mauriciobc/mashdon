#!/usr/bin/env python3
"""
Processador de receitas com dados reais da API do Mastodon
Implementa a lógica de FeedEngineImpl.java
"""

import threading
import time
from typing import List, Dict, Any, Optional
from datetime import datetime, timezone
from collections import defaultdict
import statistics
import re
import html

from mastodon_api_client import MastodonAPIClient, MastodonAPIError
from toot_quality_metrics import TootQualityMetrics


class ProcessingStats:
    """Estatísticas do processamento"""
    def __init__(self):
        self.pantry_count = 0
        self.diet_count = 0
        self.kitchen_count = 0
        self.diet_rejections = defaultdict(int)
        self.api_calls = 0
        self.errors = []


class RealDataProcessor:
    """Processa receitas usando dados reais da API do Mastodon"""
    
    def __init__(self, api_client: MastodonAPIClient):
        """
        Inicializa o processador
        
        Args:
            api_client: Cliente API do Mastodon
        """
        self.api_client = api_client
        self.stats = ProcessingStats()
    
    def process_recipe(self, recipe: Dict[str, Any]) -> Dict[str, Any]:
        """
        Processa uma receita completa seguindo a lógica de FeedEngineImpl.java
        
        Args:
            recipe: Receita a ser processada
        
        Returns:
            Dicionário com posts processados e estatísticas
        """
        self.stats = ProcessingStats()
        
        try:
            # Stage 1: Pantry
            pantry_posts = self.fetch_pantry(recipe.get('pantry', {}))
            self.stats.pantry_count = len(pantry_posts)
            
            # Stage 2: Diet
            diet_posts = self.apply_diet(pantry_posts, recipe.get('diet', {}))
            self.stats.diet_count = len(diet_posts)
            
            # Stage 3: Kitchen
            kitchen_posts = self.apply_kitchen(diet_posts, recipe.get('kitchen', {}))
            self.stats.kitchen_count = len(kitchen_posts)
            
            # Calcula métricas de qualidade
            quality_metrics = None
            try:
                quality_assessor = TootQualityMetrics(recipe)
                
                # Métricas para cada estágio
                pantry_quality = quality_assessor.calculate_aggregate_metrics(pantry_posts)
                diet_quality = quality_assessor.calculate_aggregate_metrics(diet_posts)
                kitchen_quality = quality_assessor.calculate_aggregate_metrics(kitchen_posts)
                
                # Score geral de qualidade da receita
                recipe_quality_score = quality_assessor.calculate_recipe_quality_score(kitchen_quality)
                
                quality_metrics = {
                    'pantry': pantry_quality,
                    'diet': diet_quality,
                    'kitchen': kitchen_quality,
                    'recipe_quality_score': recipe_quality_score
                }
            except Exception as e:
                self.stats.errors.append(f"Erro ao calcular métricas de qualidade: {e}")
            
            return {
                'posts': kitchen_posts,
                'stats': {
                    'pantry_count': self.stats.pantry_count,
                    'diet_count': self.stats.diet_count,
                    'kitchen_count': self.stats.kitchen_count,
                    'diet_filter_rate': (self.stats.pantry_count - self.stats.diet_count) / self.stats.pantry_count * 100 if self.stats.pantry_count > 0 else 0,
                    'kitchen_filter_rate': (self.stats.diet_count - self.stats.kitchen_count) / self.stats.diet_count * 100 if self.stats.diet_count > 0 else 0,
                    'overall_filter_rate': (self.stats.pantry_count - self.stats.kitchen_count) / self.stats.pantry_count * 100 if self.stats.pantry_count > 0 else 0,
                    'diet_rejections': dict(self.stats.diet_rejections),
                    'api_calls': self.stats.api_calls,
                    'errors': self.stats.errors
                },
                'quality_metrics': quality_metrics
            }
        except Exception as e:
            self.stats.errors.append(str(e))
            raise
    
    def fetch_pantry(self, pantry_config: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Stage 1: Busca e agrega posts de múltiplas fontes (scope + hashtags)
        
        Args:
            pantry_config: Configuração do pantry
        
        Returns:
            Lista de posts únicos
        """
        scope = pantry_config.get('scope', 'federated')
        hashtags_include = pantry_config.get('hashtags_include', [])
        hashtags_exclude = pantry_config.get('hashtags_exclude', [])
        fetch_strategy = pantry_config.get('fetch_strategy', 'mix')
        
        aggregated = []
        lock = threading.Lock()
        errors = []
        
        def fetch_scope():
            """Busca posts do scope principal"""
            try:
                if scope == 'home':
                    posts = self.api_client.get_home_timeline(limit=40)
                elif scope == 'local':
                    posts = self.api_client.get_public_timeline(local=True, remote=False, limit=40)
                elif scope == 'federated':
                    posts = self.api_client.get_public_timeline(local=False, remote=True, limit=40)
                elif scope == 'list':
                    list_id = pantry_config.get('list_id')
                    if list_id:
                        posts = self.api_client.get_list_timeline(list_id, limit=40)
                    else:
                        posts = []
                else:
                    posts = []
                
                with lock:
                    aggregated.extend(posts)
                    self.stats.api_calls += 1
            except Exception as e:
                with lock:
                    errors.append(f"Erro ao buscar scope {scope}: {e}")
        
        def fetch_hashtag(tag: str):
            """Busca posts de uma hashtag"""
            try:
                posts = self.api_client.get_hashtag_timeline(tag, limit=40)
                with lock:
                    aggregated.extend(posts)
                    self.stats.api_calls += 1
            except Exception as e:
                with lock:
                    errors.append(f"Erro ao buscar hashtag {tag}: {e}")
        
        # Inicia threads para busca paralela
        threads = []
        
        # Thread para scope
        scope_thread = threading.Thread(target=fetch_scope)
        scope_thread.start()
        threads.append(scope_thread)
        
        # Threads para hashtags (máximo 3 como no Java)
        hashtag_count = min(len(hashtags_include), 3)
        for i, tag in enumerate(hashtags_include[:hashtag_count]):
            if i > 0:
                time.sleep(1)  # Delay para respeitar rate limits
            tag_thread = threading.Thread(target=fetch_hashtag, args=(tag,))
            tag_thread.start()
            threads.append(tag_thread)
        
        # Aguarda todas as threads
        for thread in threads:
            thread.join(timeout=30)
        
        if errors:
            self.stats.errors.extend(errors)
        
        # Deduplica por ID
        seen_ids = set()
        unique_posts = []
        for post in aggregated:
            post_id = post.get('id')
            if post_id and post_id not in seen_ids:
                seen_ids.add(post_id)
                unique_posts.append(post)
        
        # Filtra por hashtags se especificado
        if hashtags_include:
            filtered = []
            for post in unique_posts:
                if self._has_matching_hashtag(post, hashtags_include):
                    filtered.append(post)
            unique_posts = filtered
        
        # Remove hashtags excluídas
        if hashtags_exclude:
            filtered = []
            for post in unique_posts:
                if not self._has_matching_hashtag(post, hashtags_exclude):
                    filtered.append(post)
            unique_posts = filtered
        
        return unique_posts
    
    def _has_matching_hashtag(self, post: Dict[str, Any], required_tags: List[str]) -> bool:
        """Verifica se post tem alguma das hashtags requeridas"""
        if not required_tags:
            return True
        
        # Normaliza tags para lowercase
        normalized_required = [tag.lower().strip().lstrip('#') for tag in required_tags if tag]
        
        if not normalized_required:
            return True
        
        # Verifica tags do post
        content_status = post.get('reblog') or post
        tags = content_status.get('tags', [])
        
        if not tags:
            return False
        
        post_tag_names = [tag.get('name', '').lower() for tag in tags if tag.get('name')]
        
        # Verifica se alguma tag corresponde
        for required in normalized_required:
            if required in post_tag_names:
                return True
        
        return False
    
    def apply_diet(self, posts: List[Dict[str, Any]], diet_config: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Stage 2: Aplica filtros rígidos (Diet)
        
        Args:
            posts: Lista de posts
            diet_config: Configuração de filtros
        
        Returns:
            Lista de posts que passaram nos filtros
        """
        if not diet_config:
            return posts
        
        result = []
        hard_filters = diet_config.get('hard_filters', {})
        keyword_blocklist = diet_config.get('keyword_blocklist', [])
        
        for post in posts:
            passed, reason = self._pass_diet(post, hard_filters, keyword_blocklist)
            if passed:
                result.append(post)
            else:
                self.stats.diet_rejections[reason] += 1
        
        return result
    
    def _pass_diet(self, post: Dict[str, Any], hard_filters: Dict[str, Any], 
                   keyword_blocklist: List[str]):
        """
        Verifica se post passa nos filtros do Diet
        
        Returns:
            (passou, motivo_rejeição)
        """
        content_status = post.get('reblog') or post
        
        # 1. Keyword Blocklist
        if keyword_blocklist:
            content = (content_status.get('content') or '').lower()
            spoiler = (content_status.get('spoiler_text') or '').lower()
            
            # Remove HTML tags para busca
            content = self._strip_html(content)
            spoiler = self._strip_html(spoiler)
            
            for keyword in keyword_blocklist:
                keyword_lower = keyword.lower()
                if keyword_lower in content or keyword_lower in spoiler:
                    return False, f"keyword_blocklist:{keyword}"
        
        if not hard_filters:
            return True, "passed"
        
        # 2. Alt Text Gate
        if hard_filters.get('must_have_alt_text', False):
            media_attachments = content_status.get('media_attachments', [])
            if media_attachments:
                for att in media_attachments:
                    description = att.get('description') or ''
                    if not description.strip():
                        return False, "missing_alt_text"
        
        # 3. Sensitive Media
        if hard_filters.get('no_sensitive_media', False):
            if content_status.get('sensitive', False):
                return False, "sensitive_media"
        
        # 4. Min Content Length
        min_length = hard_filters.get('min_content_length', 0)
        if min_length > 0:
            text = self._get_stripped_text(content_status)
            if len(text) < min_length:
                return False, f"min_content_length:{min_length}"
        
        return True, "passed"
    
    def _strip_html(self, html_text: str) -> str:
        """Remove tags HTML e decodifica entidades"""
        if not html_text:
            return ""
        # Decodifica entidades HTML
        text = html.unescape(html_text)
        # Remove tags HTML
        text = re.sub(r'<[^>]+>', '', text)
        return text
    
    def _get_stripped_text(self, post: Dict[str, Any]) -> str:
        """Obtém texto do post sem HTML"""
        content = post.get('content') or ''
        return self._strip_html(content)
    
    def apply_kitchen(self, posts: List[Dict[str, Any]], kitchen_config: Dict[str, Any]) -> List[Dict[str, Any]]:
        """
        Stage 3: Calcula scores, aplica heat threshold e ordena
        
        Args:
            posts: Lista de posts
            kitchen_config: Configuração do kitchen
        
        Returns:
            Lista de posts processados e ordenados
        """
        if not kitchen_config:
            return posts
        
        now = datetime.now(timezone.utc)
        
        # 1. Calcula scores
        scored_posts = []
        for post in posts:
            score = self._calculate_score(post, kitchen_config, now)
            scored_posts.append((post, score))
        
        # 2. Aplica percentile threshold (heat)
        modifiers = kitchen_config.get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'heat' and mod.get('percentile_threshold'):
                threshold = self._calculate_percentile(
                    [score for _, score in scored_posts],
                    mod['percentile_threshold']
                )
                scored_posts = [(p, s) for p, s in scored_posts if s >= threshold]
        
        # 3. Ordena
        base_sort = kitchen_config.get('base_sort', 'score')
        if base_sort == 'chronological':
            scored_posts.sort(key=lambda x: self._get_created_at(x[0]) or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
        else:
            # Default: score
            scored_posts.sort(key=lambda x: x[1], reverse=True)
        
        # 4. Unwrap
        return [post for post, _ in scored_posts]
    
    def _calculate_score(self, post: Dict[str, Any], kitchen_config: Dict[str, Any], 
                        now: datetime) -> float:
        """Calcula score de engajamento (mesma fórmula do Java)"""
        content = post.get('reblog') or post
        
        favourites = content.get('favourites_count', 0) or 0
        reblogs = content.get('reblogs_count', 0) or 0
        replies = content.get('replies_count', 0) or 0
        
        score = (favourites * 1.0) + (reblogs * 2.5) + (replies * 1.5)
        
        # Aplica modificadores
        modifiers = kitchen_config.get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'freshness' and mod.get('decay_minutes'):
                created_at = self._get_created_at(content)
                if created_at:
                    age_minutes = (now - created_at).total_seconds() / 60
                    decay = mod['decay_minutes']
                    factor = max(0, 1.0 - (age_minutes / decay))
                    score *= factor
        
        return score
    
    def _get_created_at(self, post: Dict[str, Any]) -> Optional[datetime]:
        """Obtém data de criação do post"""
        created_at_str = post.get('created_at')
        if not created_at_str:
            return None
        
        try:
            # Formato ISO 8601
            if 'T' in created_at_str:
                # Remove timezone info se presente e adiciona UTC
                dt_str = created_at_str.split('+')[0].split('Z')[0]
                return datetime.fromisoformat(dt_str).replace(tzinfo=timezone.utc)
        except (ValueError, AttributeError, TypeError) as e:
            # Registra erro para diagnóstico, mas não interrompe o processamento
            self.stats.errors.append(f"Erro ao parsear data '{created_at_str}': {e}")
        except (KeyboardInterrupt, SystemExit):
            # Permite que exceções de sistema sejam propagadas
            raise
        
        return None
    
    def _calculate_percentile(self, scores: List[float], percentile: int) -> float:
        """Calcula threshold de percentil"""
        if not scores:
            return 0.0
        
        if percentile <= 0:
            return -1.0  # Show all
        
        if percentile >= 100:
            return max(scores)
        
        sorted_scores = sorted(scores)
        index = int((percentile / 100.0) * len(sorted_scores)) - 1
        return sorted_scores[max(0, index)]

