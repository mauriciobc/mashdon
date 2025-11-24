#!/usr/bin/env python3
"""
Script para avaliar receitas do Feed Chef, comparar resultados e gerar métricas
Uso: python3 evaluate_recipes.py [account_id] [options]
"""

import sys
import json
import subprocess
import argparse
from pathlib import Path
from datetime import datetime, timedelta
from typing import Dict, List, Any, Optional
from collections import defaultdict
import statistics

# Importa funções dos outros scripts
sys.path.insert(0, str(Path(__file__).parent))
from read_recipes import read_recipes, list_all_recipes, check_device, PACKAGE_NAME

# Imports para API
try:
    from mastodon_api_client import MastodonAPIClient, MastodonAPIError
    from real_data_processor import RealDataProcessor
    from data_cache import DataCache
    from config_loader import ConfigLoader
    API_AVAILABLE = True
except ImportError:
    API_AVAILABLE = False

class RecipeEvaluator:
    """Avalia receitas do Feed Chef e gera métricas"""
    
    def __init__(self, api_client: Optional[MastodonAPIClient] = None, use_api: bool = False):
        """
        Inicializa o avaliador
        
        Args:
            api_client: Cliente API do Mastodon (opcional)
            use_api: Se True, usa dados reais da API
        """
        self.metrics = {}
        self.api_client = api_client
        self.use_api = use_api and API_AVAILABLE and api_client is not None
        self.processor = None
        
        if self.use_api:
            self.processor = RealDataProcessor(api_client)
    
    def evaluate_recipe(self, recipe: Dict[str, Any], sample_posts: Optional[List[Dict]] = None) -> Dict[str, Any]:
        """
        Avalia uma receita e retorna métricas
        
        Args:
            recipe: Receita a ser avaliada
            sample_posts: Lista opcional de posts de exemplo (se None, usa simulação)
        
        Returns:
            Dicionário com métricas da receita
        """
        metrics = {
            'recipe_id': recipe.get('id', 'unknown'),
            'recipe_name': recipe.get('meta', {}).get('name', 'Unnamed'),
            'evaluation_date': datetime.now().isoformat(),
            'stages': {},
            'data_source': 'api' if self.use_api else 'simulation'
        }
        
        # Stage 1: Pantry Analysis
        pantry_metrics = self._analyze_pantry(recipe.get('pantry', {}))
        metrics['stages']['pantry'] = pantry_metrics
        
        # Stage 2: Diet Analysis
        diet_metrics = self._analyze_diet(recipe.get('diet', {}))
        metrics['stages']['diet'] = diet_metrics
        
        # Stage 3: Kitchen Analysis
        kitchen_metrics = self._analyze_kitchen(recipe.get('kitchen', {}))
        metrics['stages']['kitchen'] = kitchen_metrics
        
        # Overall Recipe Score
        metrics['overall_score'] = self._calculate_overall_score(pantry_metrics, diet_metrics, kitchen_metrics)
        
        # Processa com dados reais ou simulação
        if self.use_api and self.processor:
            try:
                result = self.processor.process_recipe(recipe)
                metrics['simulation'] = {
                    'initial_posts': result['stats']['pantry_count'],
                    'after_pantry': result['stats']['pantry_count'],
                    'after_diet': result['stats']['diet_count'],
                    'after_kitchen': result['stats']['kitchen_count'],
                    'diet_filter_rate': result['stats']['diet_filter_rate'],
                    'kitchen_filter_rate': result['stats']['kitchen_filter_rate'],
                    'overall_filter_rate': result['stats']['overall_filter_rate'],
                    'diet_rejection_reasons': result['stats']['diet_rejections'],
                    'api_calls': result['stats']['api_calls'],
                    'errors': result['stats']['errors']
                }
                # Calcula estatísticas de score se houver posts
                if result['posts']:
                    scores = []
                    for post in result['posts']:
                        # Recalcula score para estatísticas
                        score = self._calculate_engagement_score_for_stats(post, recipe.get('kitchen', {}))
                        scores.append(score)
                    if scores:
                        metrics['simulation']['score_stats'] = self._calculate_score_stats(scores)
                
                # Adiciona métricas de qualidade se disponíveis
                if result.get('quality_metrics'):
                    metrics['quality_metrics'] = result['quality_metrics']
            except Exception as e:
                metrics['simulation'] = {
                    'error': str(e),
                    'initial_posts': 0
                }
        elif sample_posts:
            simulation = self._simulate_processing(recipe, sample_posts)
            metrics['simulation'] = simulation
        
        return metrics
    
    def _calculate_engagement_score_for_stats(self, post: Dict[str, Any], kitchen_config: Dict[str, Any]) -> float:
        """Calcula score para estatísticas"""
        content = post.get('reblog') or post
        favourites = content.get('favourites_count', 0) or 0
        reblogs = content.get('reblogs_count', 0) or 0
        replies = content.get('replies_count', 0) or 0
        return (favourites * 1.0) + (reblogs * 2.5) + (replies * 1.5)
    
    def _analyze_pantry(self, pantry: Dict[str, Any]) -> Dict[str, Any]:
        """Analisa configuração do Pantry"""
        scope = pantry.get('scope', 'unknown')
        hashtags_include = pantry.get('hashtags_include', [])
        hashtags_exclude = pantry.get('hashtags_exclude', [])
        fetch_strategy = pantry.get('fetch_strategy', 'mix')
        
        # Calcula complexidade de busca
        complexity_score = 1.0  # Base
        if scope == 'federated':
            complexity_score += 0.5
        elif scope == 'local':
            complexity_score += 0.3
        
        complexity_score += len(hashtags_include) * 0.2
        complexity_score += len(hashtags_exclude) * 0.1
        
        return {
            'scope': scope,
            'hashtags_include_count': len(hashtags_include),
            'hashtags_exclude_count': len(hashtags_exclude),
            'hashtags_include': hashtags_include,
            'hashtags_exclude': hashtags_exclude,
            'fetch_strategy': fetch_strategy,
            'complexity_score': round(complexity_score, 2),
            'estimated_api_calls': 1 + min(len(hashtags_include), 3),  # Max 3 hashtags
            'coverage': self._estimate_coverage(scope, hashtags_include)
        }
    
    def _analyze_diet(self, diet: Dict[str, Any]) -> Dict[str, Any]:
        """Analisa configuração do Diet (filtros)"""
        hard_filters = diet.get('hard_filters', {})
        keyword_blocklist = diet.get('keyword_blocklist', [])
        
        # Calcula severidade dos filtros
        filter_severity = 0.0
        
        if hard_filters.get('must_have_alt_text', False):
            filter_severity += 0.4  # Alto impacto
        if hard_filters.get('must_have_media', False):
            filter_severity += 0.3
        if hard_filters.get('no_sensitive_media', False):
            filter_severity += 0.2
        if hard_filters.get('min_content_length', 0) > 0:
            filter_severity += 0.1
        
        filter_severity += min(len(keyword_blocklist) * 0.05, 0.3)  # Cap em 0.3
        
        # Estima taxa de filtragem esperada
        estimated_filter_rate = self._estimate_filter_rate(hard_filters, keyword_blocklist)
        
        return {
            'must_have_alt_text': hard_filters.get('must_have_alt_text', False),
            'must_have_media': hard_filters.get('must_have_media', False),
            'no_sensitive_media': hard_filters.get('no_sensitive_media', False),
            'min_content_length': hard_filters.get('min_content_length', 0),
            'keyword_blocklist_count': len(keyword_blocklist),
            'keyword_blocklist': keyword_blocklist,
            'filter_severity': round(filter_severity, 2),
            'estimated_filter_rate': round(estimated_filter_rate, 2),
            'accessibility_focused': hard_filters.get('must_have_alt_text', False)
        }
    
    def _analyze_kitchen(self, kitchen: Dict[str, Any]) -> Dict[str, Any]:
        """Analisa configuração do Kitchen (processamento)"""
        base_sort = kitchen.get('base_sort', 'score')
        modifiers = kitchen.get('modifiers', [])
        
        # Analisa modificadores
        has_heat = False
        has_freshness = False
        has_connection = False
        heat_threshold = None
        freshness_decay = None
        
        for mod in modifiers:
            mod_type = mod.get('type', '')
            if mod_type == 'heat':
                has_heat = True
                heat_threshold = mod.get('percentile_threshold')
            elif mod_type == 'freshness':
                has_freshness = True
                freshness_decay = mod.get('decay_minutes')
            elif mod_type == 'connection':
                has_connection = True
        
        # Calcula agressividade do algoritmo
        algorithm_aggressiveness = 0.0
        if base_sort == 'score':
            algorithm_aggressiveness += 0.3
        
        if has_heat:
            if heat_threshold:
                # Threshold mais alto = mais agressivo
                algorithm_aggressiveness += (heat_threshold / 100.0) * 0.4
        
        if has_freshness:
            if freshness_decay:
                # Decay menor = mais agressivo (favorece posts novos)
                algorithm_aggressiveness += max(0, (360 - freshness_decay) / 360.0) * 0.3
        
        return {
            'base_sort': base_sort,
            'modifiers_count': len(modifiers),
            'has_heat': has_heat,
            'has_freshness': has_freshness,
            'has_connection': has_connection,
            'heat_threshold': heat_threshold,
            'freshness_decay_minutes': freshness_decay,
            'algorithm_aggressiveness': round(algorithm_aggressiveness, 2),
            'is_chronological': base_sort == 'chronological',
            'is_algorithmic': base_sort == 'score'
        }
    
    def _calculate_overall_score(self, pantry: Dict, diet: Dict, kitchen: Dict) -> Dict[str, Any]:
        """Calcula score geral da receita"""
        # Score baseado em diferentes aspectos
        scores = {
            'complexity': pantry.get('complexity_score', 1.0),
            'filtering': diet.get('filter_severity', 0.0),
            'algorithm': kitchen.get('algorithm_aggressiveness', 0.0)
        }
        
        # Normaliza scores (0-1)
        normalized = {
            'complexity': min(scores['complexity'] / 3.0, 1.0),
            'filtering': scores['filtering'],
            'algorithm': scores['algorithm']
        }
        
        # Score geral (média ponderada)
        overall = (
            normalized['complexity'] * 0.2 +
            normalized['filtering'] * 0.4 +
            normalized['algorithm'] * 0.4
        )
        
        return {
            'overall': round(overall, 2),
            'components': normalized,
            'raw_scores': scores
        }
    
    def _estimate_coverage(self, scope: str, hashtags: List[str]) -> str:
        """Estima cobertura da receita"""
        if scope == 'home':
            base = 'Personal'
        elif scope == 'local':
            base = 'Local'
        elif scope == 'federated':
            base = 'Global'
        else:
            base = 'Custom'
        
        if hashtags:
            return f"{base} + {len(hashtags)} hashtag(s)"
        return base
    
    def _estimate_filter_rate(self, hard_filters: Dict, keywords: List[str]) -> float:
        """Estima taxa de filtragem esperada (0-1)"""
        # Valores baseados em estimativas empíricas
        rate = 0.0
        
        if hard_filters.get('must_have_alt_text', False):
            rate += 0.3  # ~30% dos posts com mídia não têm alt text
        if hard_filters.get('must_have_media', False):
            rate += 0.5  # ~50% dos posts não têm mídia
        if hard_filters.get('no_sensitive_media', False):
            rate += 0.05  # ~5% marcados como sensíveis
        if hard_filters.get('min_content_length', 0) > 20:
            rate += 0.1  # ~10% muito curtos
        
        # Keywords são mais variáveis, estimativa conservadora
        rate += min(len(keywords) * 0.05, 0.2)
        
        return min(rate, 0.9)  # Cap em 90%
    
    def _simulate_processing(self, recipe: Dict, posts: List[Dict]) -> Dict[str, Any]:
        """Simula o processamento de posts através da receita"""
        pantry = recipe.get('pantry', {})
        diet = recipe.get('diet', {})
        kitchen = recipe.get('kitchen', {})
        
        initial_count = len(posts)
        
        # Stage 1: Pantry (já aplicado se posts vieram de fonte específica)
        pantry_posts = posts
        pantry_count = len(pantry_posts)
        
        # Stage 2: Diet (aplica filtros)
        diet_posts = []
        diet_reasons = defaultdict(int)
        
        for post in pantry_posts:
            passed, reason = self._apply_diet_filters(post, diet)
            if passed:
                diet_posts.append(post)
            else:
                diet_reasons[reason] += 1
        
        diet_count = len(diet_posts)
        
        # Stage 3: Kitchen (calcula scores e aplica heat)
        kitchen_posts = []
        scores = []
        
        for post in diet_posts:
            score = self._calculate_engagement_score(post, kitchen)
            scores.append(score)
            kitchen_posts.append((post, score))
        
        # Aplica heat threshold se configurado
        heat_modifier = None
        for mod in kitchen.get('modifiers', []):
            if mod.get('type') == 'heat' and mod.get('percentile_threshold'):
                heat_modifier = mod
                break
        
        if heat_modifier and scores:
            threshold = self._calculate_percentile(scores, heat_modifier['percentile_threshold'])
            kitchen_posts = [(p, s) for p, s in kitchen_posts if s >= threshold]
        
        final_count = len(kitchen_posts)
        
        return {
            'initial_posts': initial_count,
            'after_pantry': pantry_count,
            'after_diet': diet_count,
            'after_kitchen': final_count,
            'diet_filter_rate': round((pantry_count - diet_count) / pantry_count * 100, 2) if pantry_count > 0 else 0,
            'kitchen_filter_rate': round((diet_count - final_count) / diet_count * 100, 2) if diet_count > 0 else 0,
            'overall_filter_rate': round((initial_count - final_count) / initial_count * 100, 2) if initial_count > 0 else 0,
            'diet_rejection_reasons': dict(diet_reasons),
            'score_stats': self._calculate_score_stats(scores) if scores else None
        }
    
    def _apply_diet_filters(self, post: Dict, diet: Dict) -> tuple:
        """Aplica filtros do Diet a um post. Retorna (passou, motivo_rejeição)"""
        hard_filters = diet.get('hard_filters', {})
        keywords = diet.get('keyword_blocklist', [])
        
        content = post.get('content', '').lower()
        spoiler = post.get('spoiler_text', '').lower()
        
        # Keyword blocklist
        for keyword in keywords:
            if keyword.lower() in content or keyword.lower() in spoiler:
                return False, f"keyword_blocklist:{keyword}"
        
        # Alt text check
        if hard_filters.get('must_have_alt_text', False):
            media = post.get('media_attachments', [])
            if media:
                for att in media:
                    if not att.get('description') or not att['description'].strip():
                        return False, "missing_alt_text"
        
        # Sensitive media
        if hard_filters.get('no_sensitive_media', False):
            if post.get('sensitive', False):
                return False, "sensitive_media"
        
        # Min content length
        min_length = hard_filters.get('min_content_length', 0)
        if min_length > 0:
            text = post.get('content', '')
            # Remove HTML tags para contar caracteres
            import re
            text = re.sub(r'<[^>]+>', '', text)
            if len(text) < min_length:
                return False, f"min_content_length:{min_length}"
        
        return True, "passed"
    
    def _calculate_engagement_score(self, post: Dict, kitchen: Dict) -> float:
        """Calcula score de engajamento (mesma fórmula do FeedEngineImpl)"""
        content = post.get('reblog') or post
        
        favorites = content.get('favourites_count', 0) or 0
        reblogs = content.get('reblogs_count', 0) or 0
        replies = content.get('replies_count', 0) or 0
        
        score = (favorites * 1.0) + (reblogs * 2.5) + (replies * 1.5)
        
        # Aplica modificadores
        for mod in kitchen.get('modifiers', []):
            if mod.get('type') == 'freshness' and mod.get('decay_minutes'):
                created_at = content.get('created_at')
                if created_at:
                    # Simula idade do post (em produção seria calculado)
                    age_minutes = 60  # Exemplo: 1 hora
                    decay = mod['decay_minutes']
                    factor = max(0, 1.0 - (age_minutes / decay))
                    score *= factor
        
        return score
    
    def _calculate_percentile(self, scores: List[float], percentile: int) -> float:
        """Calcula threshold de percentil"""
        if not scores:
            return 0.0
        
        sorted_scores = sorted(scores)
        if percentile >= 100:
            return max(sorted_scores)
        
        index = int((percentile / 100.0) * len(sorted_scores)) - 1
        return sorted_scores[max(0, index)]
    
    def _calculate_score_stats(self, scores: List[float]) -> Dict[str, float]:
        """Calcula estatísticas dos scores"""
        if not scores:
            return {}
        
        return {
            'min': round(min(scores), 2),
            'max': round(max(scores), 2),
            'mean': round(statistics.mean(scores), 2),
            'median': round(statistics.median(scores), 2),
            'p50': round(statistics.median(scores), 2),
            'p75': round(statistics.quantiles(scores, n=4)[2] if len(scores) > 1 else scores[0], 2),
            'p90': round(statistics.quantiles(scores, n=10)[8] if len(scores) > 9 else max(scores), 2)
        }

def compare_recipes(recipes: List[Dict[str, Any]], evaluator: RecipeEvaluator, use_api: bool = False) -> Dict[str, Any]:
    """Compara múltiplas receitas"""
    evaluations = []
    for recipe in recipes:
        metrics = evaluator.evaluate_recipe(recipe)
        evaluations.append(metrics)
    
    # Agrupa métricas para comparação
    comparison = {
        'total_recipes': len(recipes),
        'recipes': evaluations,
        'summary': {
            'avg_complexity': statistics.mean([e['stages']['pantry']['complexity_score'] for e in evaluations]),
            'avg_filter_severity': statistics.mean([e['stages']['diet']['filter_severity'] for e in evaluations]),
            'avg_algorithm_aggressiveness': statistics.mean([e['stages']['kitchen']['algorithm_aggressiveness'] for e in evaluations]),
            'avg_overall_score': statistics.mean([e['overall_score']['overall'] for e in evaluations])
        }
    }
    
    return comparison

def print_metrics(metrics: Dict[str, Any], detailed: bool = False):
    """Imprime métricas formatadas"""
    print("=" * 80)
    print(f"📊 AVALIAÇÃO DA RECEITA: {metrics['recipe_name']}")
    print(f"🆔 ID: {metrics['recipe_id']}")
    print("=" * 80)
    print()
    
    # Pantry
    pantry = metrics['stages']['pantry']
    print("📦 PANTRY (Fonte de Dados):")
    print(f"   Scope: {pantry['scope']}")
    print(f"   Hashtags incluídas: {pantry['hashtags_include_count']}")
    print(f"   Hashtags excluídas: {pantry['hashtags_exclude_count']}")
    print(f"   Complexidade: {pantry['complexity_score']}/3.0")
    print(f"   Chamadas API estimadas: {pantry['estimated_api_calls']}")
    print(f"   Cobertura: {pantry['coverage']}")
    print()
    
    # Diet
    diet = metrics['stages']['diet']
    print("🥗 DIET (Filtros):")
    print(f"   Severidade dos filtros: {diet['filter_severity']}/1.0")
    print(f"   Taxa de filtragem estimada: {diet['estimated_filter_rate']*100:.1f}%")
    print(f"   Alt text obrigatório: {'✅' if diet['must_have_alt_text'] else '❌'}")
    print(f"   Mídia sensível bloqueada: {'✅' if diet['no_sensitive_media'] else '❌'}")
    print(f"   Palavras bloqueadas: {diet['keyword_blocklist_count']}")
    if diet['keyword_blocklist']:
        print(f"      {', '.join(diet['keyword_blocklist'])}")
    print()
    
    # Kitchen
    kitchen = metrics['stages']['kitchen']
    print("🍳 KITCHEN (Processamento):")
    print(f"   Ordenação: {kitchen['base_sort']}")
    print(f"   Agressividade do algoritmo: {kitchen['algorithm_aggressiveness']}/1.0")
    print(f"   Modificadores: {kitchen['modifiers_count']}")
    if kitchen['has_heat']:
        print(f"      - Heat threshold: {kitchen['heat_threshold']}%")
    if kitchen['has_freshness']:
        print(f"      - Freshness decay: {kitchen['freshness_decay_minutes']} min")
    print()
    
    # Overall Score
    overall = metrics['overall_score']
    print("⭐ SCORE GERAL:")
    print(f"   Score: {overall['overall']}/1.0")
    print(f"   Componentes:")
    print(f"      - Complexidade: {overall['components']['complexity']:.2f}")
    print(f"      - Filtragem: {overall['components']['filtering']:.2f}")
    print(f"      - Algoritmo: {overall['components']['algorithm']:.2f}")
    print()
    
    # Simulation (se disponível)
    if 'simulation' in metrics and detailed:
        sim = metrics['simulation']
        print("🔄 SIMULAÇÃO DE PROCESSAMENTO:")
        print(f"   Posts iniciais: {sim['initial_posts']}")
        print(f"   Após Pantry: {sim['after_pantry']}")
        print(f"   Após Diet: {sim['after_diet']} (filtrados: {sim['diet_filter_rate']:.1f}%)")
        print(f"   Após Kitchen: {sim['after_kitchen']} (filtrados: {sim['kitchen_filter_rate']:.1f}%)")
        print(f"   Taxa total de filtragem: {sim['overall_filter_rate']:.1f}%")
        if sim.get('score_stats'):
            stats = sim['score_stats']
            print(f"   Estatísticas de score:")
            print(f"      - Média: {stats['mean']:.2f}")
            print(f"      - Mediana: {stats['median']:.2f}")
            print(f"      - P90: {stats['p90']:.2f}")
        print()
    
    # Quality Metrics (se disponível)
    if 'quality_metrics' in metrics:
        qm = metrics['quality_metrics']
        kitchen_qm = qm.get('kitchen', {})
        recipe_score = qm.get('recipe_quality_score', 0)
        
        print("=" * 80)
        print("📊 MÉTRICAS DE QUALIDADE DOS TOOTS")
        print("=" * 80)
        print()
        print(f"⭐ Score de Qualidade da Receita: {recipe_score:.3f}/1.0")
        print()
        print("📈 Estatísticas dos Toots Finais:")
        print(f"   Total de toots: {kitchen_qm.get('total_toots', 0)}")
        print(f"   Toots válidos: {kitchen_qm.get('valid_toots', 0)} ({kitchen_qm.get('validity_rate', 0):.1f}%)")
        print(f"   Toots inválidos: {kitchen_qm.get('invalid_toots', 0)}")
        print()
        print("📊 Scores de Qualidade:")
        print(f"   Média: {kitchen_qm.get('avg_quality_score', 0):.2f}")
        print(f"   Mediana: {kitchen_qm.get('median_quality_score', 0):.2f}")
        print(f"   Score de Relevância Média: {kitchen_qm.get('avg_relevance_score', 0):.3f}/1.0")
        print()
        
        # Percentis
        quality_percentiles = kitchen_qm.get('quality_percentiles', {})
        if quality_percentiles:
            print("📈 Percentis de Qualidade:")
            print(f"   P25: {quality_percentiles.get('p25', 0):.2f}")
            print(f"   P50: {quality_percentiles.get('p50', 0):.2f}")
            print(f"   P75: {quality_percentiles.get('p75', 0):.2f}")
            print(f"   P90: {quality_percentiles.get('p90', 0):.2f}")
            print()
        
        # Distribuição
        quality_dist = kitchen_qm.get('quality_distribution', {})
        if quality_dist:
            print("📊 Distribuição de Qualidade:")
            print(f"   Baixa: {quality_dist.get('low', 0)} toots")
            print(f"   Média: {quality_dist.get('medium', 0)} toots")
            print(f"   Alta: {quality_dist.get('high', 0)} toots")
            print(f"   Muito Alta: {quality_dist.get('very_high', 0)} toots")
            print()
        
        # Razões de rejeição (se houver)
        rejection_reasons = kitchen_qm.get('rejection_reasons', {})
        if rejection_reasons:
            print("⚠️  Razões de Rejeição:")
            for reason, count in rejection_reasons.items():
                print(f"   - {reason}: {count} toots")
            print()

def main():
    parser = argparse.ArgumentParser(description='Avalia receitas do Feed Chef')
    parser.add_argument('account_id', nargs='?', help='Account ID para ler receitas do emulador')
    parser.add_argument('--recipe-file', help='Arquivo JSON com receita(s)')
    parser.add_argument('--compare', action='store_true', help='Compara múltiplas receitas')
    parser.add_argument('--detailed', action='store_true', help='Mostra métricas detalhadas')
    parser.add_argument('--output', help='Salva métricas em arquivo JSON')
    parser.add_argument('--simulate', action='store_true', help='Simula processamento (requer posts de exemplo)')
    parser.add_argument('--use-api', action='store_true', help='Usa dados reais da API do Mastodon')
    parser.add_argument('--config', help='Arquivo de configuração (padrão: config.json)')
    parser.add_argument('--html', action='store_true', help='Gera relatório HTML simples')
    parser.add_argument('--html-detailed', action='store_true', help='Gera relatório HTML detalhado com gráficos')
    parser.add_argument('--pdf', action='store_true', help='Gera relatório PDF')
    parser.add_argument('--recommendations', action='store_true', help='Gera recomendações automáticas')
    
    args = parser.parse_args()
    
    # Configura API se solicitado
    api_client = None
    if args.use_api:
        if not API_AVAILABLE:
            print("❌ Erro: Dependências da API não disponíveis. Instale: pip install requests python-dateutil")
            sys.exit(1)
        
        try:
            config_loader = ConfigLoader(args.config)
            mastodon_config = config_loader.get_mastodon_config()
            
            instance_url = mastodon_config.get('instance_url')
            access_token = mastodon_config.get('access_token')
            
            if not instance_url:
                print("❌ Erro: MASTODON_INSTANCE_URL não configurado")
                print("   Configure via variável de ambiente ou config.json")
                sys.exit(1)
            
            api_client = MastodonAPIClient(instance_url, access_token)
            
            # Testa conexão
            print("🔌 Testando conexão com API...")
            if api_client.test_connection():
                print("✅ Conexão OK!")
            else:
                print("⚠️  Aviso: Não foi possível conectar à API")
        except Exception as e:
            print(f"❌ Erro ao configurar API: {e}")
            sys.exit(1)
    
    evaluator = RecipeEvaluator(api_client=api_client, use_api=args.use_api)
    recipes = []
    
    # Carrega receitas
    if args.recipe_file:
        with open(args.recipe_file, 'r', encoding='utf-8') as f:
            data = json.load(f)
            if isinstance(data, list):
                recipes = data
            else:
                recipes = [data]
    elif args.account_id:
        if not check_device():
            print("❌ Nenhum dispositivo conectado!")
            sys.exit(1)
        recipes = read_recipes(args.account_id)
        if not recipes:
            print(f"❌ Nenhuma receita encontrada para {args.account_id}")
            sys.exit(1)
    else:
        # Lista todas as receitas disponíveis
        if check_device():
            account_ids = list_all_recipes()
            if not account_ids:
                print("❌ Nenhuma receita encontrada no emulador!")
                sys.exit(1)
            
            print("📋 Receitas disponíveis:")
            for acc_id in account_ids:
                print(f"   - {acc_id}")
            print()
            print("💡 Use: python3 evaluate_recipes.py <account_id>")
            sys.exit(0)
        else:
            print("❌ Nenhum dispositivo conectado e nenhum arquivo fornecido!")
            parser.print_help()
            sys.exit(1)
    
    if not recipes:
        print("❌ Nenhuma receita encontrada!")
        sys.exit(1)
    
    # Avalia receitas
    if args.compare and len(recipes) > 1:
        comparison = compare_recipes(recipes, evaluator, args.use_api)
        
        print("=" * 80)
        print("📊 COMPARAÇÃO DE RECEITAS")
        print("=" * 80)
        print()
        
        for i, metrics in enumerate(comparison['recipes'], 1):
            print(f"\n{'='*80}")
            print(f"RECEITA {i}/{len(recipes)}: {metrics['recipe_name']}")
            print('='*80)
            print_metrics(metrics, args.detailed)
            
            # Gera recomendações se solicitado
            if args.recommendations:
                try:
                    from recommendation_engine import RecommendationEngine
                    
                    recipe = recipes[i - 1]
                    engine = RecommendationEngine()
                    recommendations = engine.generate_recommendations(recipe, recipes, metrics)
                    
                    if recommendations:
                        print("\n💡 RECOMENDAÇÕES:")
                        print(engine.format_recommendations(recommendations))
                except Exception as e:
                    pass  # Ignora erros em comparação
        
        print("\n" + "=" * 80)
        print("📈 RESUMO COMPARATIVO")
        print("=" * 80)
        summary = comparison['summary']
        print(f"   Média de complexidade: {summary['avg_complexity']:.2f}")
        print(f"   Média de severidade de filtros: {summary['avg_filter_severity']:.2f}")
        print(f"   Média de agressividade: {summary['avg_algorithm_aggressiveness']:.2f}")
        print(f"   Score médio geral: {summary['avg_overall_score']:.2f}")
        
        if args.output:
            with open(args.output, 'w', encoding='utf-8') as f:
                json.dump(comparison, f, indent=2, ensure_ascii=False)
            print(f"\n💾 Comparação salva em: {args.output}")
        
        # Gera relatórios para comparação (apenas HTML detalhado faz sentido)
        if args.html_detailed:
            try:
                from report_templates import ReportGenerator
                
                reports_dir = Path('reports')
                reports_dir.mkdir(exist_ok=True)
                
                timestamp = datetime.now().strftime('%Y%m%d_%H%M%S')
                generator = ReportGenerator()
                
                # Gera relatório para cada receita
                for i, metrics in enumerate(comparison['recipes'], 1):
                    recipe_id = metrics.get('recipe_id', f'recipe_{i}')
                    html_path = generator.generate_html_detailed(
                        metrics,
                        str(reports_dir / f'comparison_{recipe_id}_{timestamp}.html')
                    )
                    print(f"📄 Relatório {i} salvo em: {html_path}")
            except Exception as e:
                print(f"⚠️  Erro ao gerar relatórios: {e}")
    else:
        # Avalia receita única ou primeira
        recipe = recipes[0] if recipes else None
        if not recipe:
            print("❌ Nenhuma receita para avaliar!")
            sys.exit(1)
        
        metrics = evaluator.evaluate_recipe(recipe)
        print_metrics(metrics, args.detailed)
        
        # Gera recomendações se solicitado
        if args.recommendations:
            try:
                from recommendation_engine import RecommendationEngine
                from algorithm_improvement_analyzer import AlgorithmImprovementAnalyzer
                
                engine = RecommendationEngine()
                recommendations = engine.generate_recommendations(recipe, recipes, metrics)
                
                if recommendations:
                    print("\n" + "=" * 80)
                    print("💡 RECOMENDAÇÕES")
                    print("=" * 80)
                    print(engine.format_recommendations(recommendations))
                    print()
                
                # Análise de melhorias baseada em qualidade
                quality_metrics = metrics.get('quality_metrics')
                if quality_metrics:
                    analyzer = AlgorithmImprovementAnalyzer()
                    improvement_report = analyzer.generate_improvement_report(recipe, quality_metrics)
                    print(improvement_report)
                elif not recommendations:
                    print("\n✅ Nenhuma recomendação - receita está bem configurada!")
            except ImportError:
                print("⚠️  Engine de recomendações não disponível")
            except Exception as e:
                print(f"⚠️  Erro ao gerar recomendações: {e}")
        
        if args.output:
            with open(args.output, 'w', encoding='utf-8') as f:
                json.dump(metrics, f, indent=2, ensure_ascii=False)
            print(f"💾 Métricas salvas em: {args.output}")
        
        # Gera relatórios HTML/PDF
        if args.html or args.html_detailed or args.pdf:
            try:
                from report_templates import ReportGenerator
                
                reports_dir = Path('reports')
                reports_dir.mkdir(exist_ok=True)
                
                recipe_id = metrics.get('recipe_id', 'unknown')
                timestamp = datetime.now().strftime('%Y%m%d_%H%M%S')
                
                generator = ReportGenerator()
                
                if args.html or args.html_detailed:
                    if args.html_detailed:
                        html_path = generator.generate_html_detailed(
                            metrics,
                            str(reports_dir / f'report_{recipe_id}_{timestamp}_detailed.html')
                        )
                        print(f"📄 Relatório HTML detalhado salvo em: {html_path}")
                    else:
                        html_path = generator.generate_html_simple(
                            metrics,
                            str(reports_dir / f'report_{recipe_id}_{timestamp}.html')
                        )
                        print(f"📄 Relatório HTML salvo em: {html_path}")
                    
                    # Gera PDF se solicitado
                    if args.pdf:
                        pdf_path = generator.generate_pdf(
                            html_path,
                            str(reports_dir / f'report_{recipe_id}_{timestamp}.pdf')
                        )
                        print(f"📕 Relatório PDF salvo em: {pdf_path}")
                elif args.pdf:
                    # Gera HTML temporário para PDF
                    html_path = generator.generate_html_simple(
                        metrics,
                        str(reports_dir / f'report_{recipe_id}_{timestamp}_temp.html')
                    )
                    pdf_path = generator.generate_pdf(
                        html_path,
                        str(reports_dir / f'report_{recipe_id}_{timestamp}.pdf')
                    )
                    # Remove HTML temporário
                    Path(html_path).unlink()
                    print(f"📕 Relatório PDF salvo em: {pdf_path}")
            except ImportError as e:
                print(f"⚠️  Erro: {e}")
                print("   Instale as dependências: pip install Jinja2 weasyprint")
            except Exception as e:
                print(f"❌ Erro ao gerar relatório: {e}")

if __name__ == "__main__":
    main()

