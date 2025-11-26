import json
import os
from collections import Counter
from datetime import datetime
from typing import Dict, List, Any, Optional
import math

class DecisionsAnalyzer:
    def __init__(self):
        self.session_data: Optional[Dict[str, Any]] = None
        self.all_sessions: List[Dict[str, Any]] = []

    def load_session(self, filepath: str) -> bool:
        """Carrega uma sessão individual de um arquivo JSON."""
        try:
            with open(filepath, 'r', encoding='utf-8') as f:
                self.session_data = json.load(f)
            return True
        except Exception as e:
            print(f"Erro ao carregar sessão: {e}")
            return False

    def load_all_sessions(self, directory: str) -> int:
        """Carrega todas as sessões de um diretório."""
        self.all_sessions = []
        count = 0
        if not os.path.exists(directory):
            return 0
            
        for filename in os.listdir(directory):
            if filename.endswith('.json') and 'session' in filename:
                try:
                    filepath = os.path.join(directory, filename)
                    with open(filepath, 'r', encoding='utf-8') as f:
                        data = json.load(f)
                        self.all_sessions.append(data)
                        count += 1
                except Exception:
                    continue
        
        # Ordena por timestamp (mais recente primeiro)
        self.all_sessions.sort(key=lambda x: x.get('timestamp', ''), reverse=True)
        
        if self.all_sessions:
            self.session_data = self.all_sessions[0]
            
        return count

    def get_funnel_stats(self) -> Dict[str, Any]:
        """Retorna estatísticas do funil de conversão."""
        if not self.session_data:
            return {}

        stages = self.session_data.get('stages', {})
        pantry = stages.get('pantry', {})
        diet = stages.get('diet', {})
        kitchen = stages.get('kitchen', {})

        fetched = pantry.get('fetched_count', 0)
        deduplicated = pantry.get('deduplicated_count', 0)
        hashtag_filtered = pantry.get('hashtag_filtered_count', 0)
        
        diet_input = diet.get('input_count', 0)
        diet_output = diet.get('output_count', 0)
        
        kitchen_input = kitchen.get('input_count', 0)
        kitchen_output = kitchen.get('output_count', 0)

        # Se não houver contagem explícita de kitchen output, inferir do número de decisões rankeadas
        if kitchen_output == 0 and kitchen.get('decisions'):
             kitchen_output = len([d for d in kitchen.get('decisions', []) if d.get('rank', -1) != -1])

        return {
            'fetched': fetched,
            'deduplicated': deduplicated,
            'hashtag_filtered': hashtag_filtered,
            'diet_input': diet_input,
            'diet_output': diet_output,
            'kitchen_input': kitchen_input,
            'kitchen_output': kitchen_output,
            'conversion_pantry_diet': (diet_output / diet_input * 100) if diet_input > 0 else 0,
            'conversion_diet_kitchen': (kitchen_output / kitchen_input * 100) if kitchen_input > 0 else 0,
            'total_conversion': (kitchen_output / fetched * 100) if fetched > 0 else 0
        }

    def get_diet_breakdown(self) -> Dict[str, Any]:
        """Analisa motivos de filtragem no estágio Diet."""
        if not self.session_data:
            return {}

        decisions = self.session_data.get('stages', {}).get('diet', {}).get('decisions', [])
        
        reasons = Counter()
        keyword_blocks = Counter()
        filtered_count = 0
        total_processed = len(decisions)

        for d in decisions:
            if d.get('verdict') == 'FILTERED':
                filtered_count += 1
                reason = d.get('reason', 'unknown')
                reasons[reason] += 1
                
                if reason == 'keyword_blocklist':
                    details = d.get('details', '')
                    # Tenta extrair a palavra chave dos detalhes se possível
                    # Formato esperado: "Found blocked keyword: X"
                    if 'Found blocked keyword:' in details:
                        keyword = details.split('Found blocked keyword:')[-1].strip()
                        keyword_blocks[keyword] += 1

        return {
            'total_decisions': total_processed,
            'filtered_count': filtered_count,
            'pass_rate': ((total_processed - filtered_count) / total_processed * 100) if total_processed > 0 else 0,
            'reasons_breakdown': dict(reasons.most_common()),
            'top_blocked_keywords': dict(keyword_blocks.most_common(10))
        }

    def get_score_distribution(self) -> Dict[str, Any]:
        """Retorna distribuição de scores do Kitchen."""
        if not self.session_data:
            return {}

        decisions = self.session_data.get('stages', {}).get('kitchen', {}).get('decisions', [])
        scores = []
        
        top_posts = []

        for d in decisions:
            score_data = d.get('score_breakdown', {})
            final_score = score_data.get('final_score', 0.0)
            scores.append(final_score)
            
            rank = d.get('rank', -1)
            if rank != -1: # Apenas posts que entraram no feed final
                top_posts.append({
                    'id': d.get('post_id'),
                    'rank': rank,
                    'score': final_score,
                    'breakdown': score_data
                })

        if not scores:
            return {}

        scores.sort()
        n = len(scores)

        def percentile(p):
            k = (n - 1) * p
            f = math.floor(k)
            c = math.ceil(k)
            if f == c:
                return scores[int(k)]
            d0 = scores[int(f)]
            d1 = scores[int(c)]
            return d0 + (d1 - d0) * (k - f)

        # Ordenar top posts por rank
        top_posts.sort(key=lambda x: x['rank'])

        return {
            'min': scores[0],
            'max': scores[-1],
            'avg': sum(scores) / n,
            'p25': percentile(0.25),
            'p50': percentile(0.50),
            'p75': percentile(0.75),
            'p90': percentile(0.90),
            'top_10': top_posts[:10],
            'eliminated_count': len([d for d in decisions if d.get('rank', -1) == -1])
        }

    def get_author_stats(self) -> Dict[str, Any]:
        """Analisa autores e instâncias."""
        if not self.session_data:
            return {}

        # Usamos decisões do Diet para ter o universo completo de autores vistos
        diet_decisions = self.session_data.get('stages', {}).get('diet', {}).get('decisions', [])
        
        authors = Counter()
        instances = Counter()
        
        # Mapear status (FILTERED/PASSED) por autor/instância
        author_status = {} # {author: {'passed': 0, 'filtered': 0}}
        instance_status = {}

        for d in diet_decisions:
            author_full = d.get('author', 'unknown')
            
            # Parse instance
            parts = author_full.split('@')
            instance = parts[-1] if len(parts) > 1 else 'unknown'
            
            authors[author_full] += 1
            instances[instance] += 1
            
            verdict = d.get('verdict', 'PASSED')
            is_passed = verdict == 'PASSED'
            
            if author_full not in author_status:
                author_status[author_full] = {'passed': 0, 'filtered': 0, 'total': 0}
            author_status[author_full]['total'] += 1
            author_status[author_full]['passed' if is_passed else 'filtered'] += 1
            
            if instance not in instance_status:
                instance_status[instance] = {'passed': 0, 'filtered': 0, 'total': 0}
            instance_status[instance]['total'] += 1
            instance_status[instance]['passed' if is_passed else 'filtered'] += 1

        return {
            'top_authors': dict(authors.most_common(10)),
            'top_instances': dict(instances.most_common(10)),
            'instance_stats': instance_status,
            'unique_authors': len(authors),
            'unique_instances': len(instances)
        }

    def get_performance_stats(self) -> Dict[str, Any]:
        """Retorna métricas de performance."""
        if not self.session_data:
            return {}

        pantry = self.session_data.get('stages', {}).get('pantry', {})
        duration = pantry.get('duration_ms', 0)
        fetched = pantry.get('fetched_count', 0)

        return {
            'pantry_duration_ms': duration,
            'throughput_posts_sec': (fetched / (duration / 1000)) if duration > 0 else 0,
            'timestamp': self.session_data.get('timestamp')
        }

    def compare_sessions(self, session_indices: List[int] = None) -> Dict[str, Any]:
        """Compara múltiplas sessões (default: últimas 5)."""
        if not self.all_sessions:
            return {}
            
        target_sessions = []
        if session_indices:
            for idx in session_indices:
                if 0 <= idx < len(self.all_sessions):
                    target_sessions.append(self.all_sessions[idx])
        else:
            target_sessions = self.all_sessions[:5] # Últimas 5 por padrão
            
        comparison = {
            'timestamps': [],
            'total_yield': [], # Kitchen Output
            'filter_rates': [], # Diet Filter Rate
            'avg_scores': [],
            'durations': []
        }
        
        for session in target_sessions:
            self.session_data = session # Temporariamente seta como atual para reusar métodos
            
            funnel = self.get_funnel_stats()
            diet = self.get_diet_breakdown()
            scores = self.get_score_distribution()
            perf = self.get_performance_stats()
            
            comparison['timestamps'].append(session.get('timestamp', ''))
            comparison['total_yield'].append(funnel.get('kitchen_output', 0))
            comparison['filter_rates'].append(100 - diet.get('pass_rate', 0))
            comparison['avg_scores'].append(scores.get('avg', 0))
            comparison['durations'].append(perf.get('pantry_duration_ms', 0))
            
        # Reset session data para a mais recente (ou a que estava antes)
        if self.all_sessions:
            self.session_data = self.all_sessions[0]
            
        return comparison

