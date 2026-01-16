#!/usr/bin/env python3
"""
Análise detalhada dos logs de decisão para identificar problemas nos rankings
de freshness, sentiment e trend.
"""

import json
import os
import sys
from collections import defaultdict, Counter
from datetime import datetime
from typing import Dict, List, Any, Optional
import statistics

class RankingIssueAnalyzer:
    def __init__(self):
        self.issues = []
        self.stats = {
            'total_decisions': 0,
            'missing_freshness': 0,
            'missing_sentiment': 0,
            'missing_trend': 0,
            'zero_scores': 0,
            'identical_scores': 0,
            'ranking_anomalies': []
        }
    
    def analyze_session(self, session_data: Dict[str, Any]) -> Dict[str, Any]:
        """Analisa uma sessão individual e identifica problemas."""
        kitchen = session_data.get('stages', {}).get('kitchen', {})
        decisions = kitchen.get('decisions', [])
        
        if not decisions:
            return {'error': 'No kitchen decisions found'}
        
        analysis = {
            'session_id': session_data.get('session_id'),
            'recipe_id': session_data.get('recipe_id'),
            'timestamp': session_data.get('timestamp'),
            'issues': [],
            'score_breakdown_stats': self._analyze_score_breakdowns(decisions),
            'ranking_issues': self._analyze_rankings(decisions),
            'modifier_issues': self._analyze_modifiers(decisions)
        }
        
        return analysis
    
    def _analyze_score_breakdowns(self, decisions: List[Dict]) -> Dict[str, Any]:
        """Analisa a estrutura dos score_breakdowns."""
        stats = {
            'total': len(decisions),
            'has_freshness': 0,
            'has_sentiment': 0,
            'has_trend': 0,
            'freshness_values': [],
            'sentiment_values': [],
            'trend_values': [],
            'base_scores': [],
            'final_scores': []
        }
        
        for decision in decisions:
            breakdown = decision.get('score_breakdown', {})
            
            # Coletar scores base e finais
            base = breakdown.get('base', 0.0)
            final = breakdown.get('final_score', 0.0)
            stats['base_scores'].append(base)
            stats['final_scores'].append(final)
            
            # Verificar presença de modificadores
            if 'freshness_factor' in breakdown and breakdown['freshness_factor'] is not None:
                stats['has_freshness'] += 1
                stats['freshness_values'].append(breakdown['freshness_factor'])
            else:
                self.stats['missing_freshness'] += 1
            
            if 'sentiment_boost' in breakdown and breakdown['sentiment_boost'] is not None:
                stats['has_sentiment'] += 1
                stats['sentiment_values'].append(breakdown['sentiment_boost'])
            else:
                self.stats['missing_sentiment'] += 1
            
            if 'trend_boost' in breakdown and breakdown['trend_boost'] is not None:
                stats['has_trend'] += 1
                stats['trend_values'].append(breakdown['trend_boost'])
            else:
                self.stats['missing_trend'] += 1
        
        # Calcular estatísticas
        if stats['freshness_values']:
            stats['freshness_stats'] = {
                'min': min(stats['freshness_values']),
                'max': max(stats['freshness_values']),
                'avg': statistics.mean(stats['freshness_values']),
                'median': statistics.median(stats['freshness_values'])
            }
        
        if stats['sentiment_values']:
            stats['sentiment_stats'] = {
                'min': min(stats['sentiment_values']),
                'max': max(stats['sentiment_values']),
                'avg': statistics.mean(stats['sentiment_values']),
                'median': statistics.median(stats['sentiment_values'])
            }
        
        if stats['trend_values']:
            stats['trend_stats'] = {
                'min': min(stats['trend_values']),
                'max': max(stats['trend_values']),
                'avg': statistics.mean(stats['trend_values']),
                'median': statistics.median(stats['trend_values'])
            }
        
        stats['base_stats'] = {
            'min': min(stats['base_scores']),
            'max': max(stats['base_scores']),
            'avg': statistics.mean(stats['base_scores']),
            'median': statistics.median(stats['base_scores'])
        }
        
        stats['final_stats'] = {
            'min': min(stats['final_scores']),
            'max': max(stats['final_scores']),
            'avg': statistics.mean(stats['final_scores']),
            'median': statistics.median(stats['final_scores'])
        }
        
        return stats
    
    def _analyze_rankings(self, decisions: List[Dict]) -> List[Dict[str, Any]]:
        """Identifica problemas no ranking."""
        issues = []
        
        # Filtrar apenas decisões com rank válido
        ranked = [d for d in decisions if d.get('rank', -1) > 0]
        ranked.sort(key=lambda x: x.get('rank', 999))
        
        if len(ranked) < 2:
            return issues
            
        # Group by score to analyze tie-breakers
        from itertools import groupby
        
        # Add final_score to dict for easier access
        for r in ranked:
            r['final_score'] = r.get('score_breakdown', {}).get('final_score', 0.0)
            
        # Check strict ordering first
        for i in range(len(ranked) - 1):
            current = ranked[i]
            next_item = ranked[i + 1]
            
            # Allow for small floating point differences
            if current['final_score'] < next_item['final_score'] - 0.0001:
                 issues.append({
                    'type': 'ranking_order',
                    'rank': current.get('rank'),
                    'post_id': current.get('post_id'),
                    'score': current['final_score'],
                    'next_rank': next_item.get('rank'),
                    'next_post_id': next_item.get('post_id'),
                    'next_score': next_item['final_score'],
                    'severity': 'high'
                })

        # Analyze tie-breaker groups
        # Note: Since the list is sorted by rank, items with identical scores SHOULD be adjacent
        # providing the sort is stable/correct. If they are not adjacent, it's a ranking order issue caught above.
        
        # Use simple iteration to find groups of identical scores
        i = 0
        while i < len(ranked):
            current_score = ranked[i]['final_score']
            group = [ranked[i]]
            j = i + 1
            while j < len(ranked) and abs(ranked[j]['final_score'] - current_score) < 0.0001:
                group.append(ranked[j])
                j += 1
            
            if len(group) > 1:
                self.stats['identical_scores'] += len(group)
                # Check consistency within group (should be sorted by engagement, then recency)
                # We can't easily check engagement/recency here as we don't have that data in the decision log fully
                # But we can report the group size
                issues.append({
                    'type': 'tie_breaker_group',
                    'score': current_score,
                    'count': len(group),
                    'ranks': f"{group[0].get('rank')} - {group[-1].get('rank')}",
                    'severity': 'info'
                })
            
            i = j
            
        
        # Verificar se há muitos scores zero
        zero_scores = [d for d in ranked if d.get('score_breakdown', {}).get('final_score', 0.0) == 0.0]
        if len(zero_scores) > len(ranked) * 0.5:
            issues.append({
                'type': 'too_many_zeros',
                'count': len(zero_scores),
                'percentage': (len(zero_scores) / len(ranked)) * 100,
                'severity': 'high'
            })
            self.stats['zero_scores'] = len(zero_scores)
        
        return issues
    
    def _analyze_modifiers(self, decisions: List[Dict]) -> Dict[str, Any]:
        """Analisa se os modificadores estão sendo aplicados corretamente."""
        issues = {
            'freshness': {
                'expected': False,
                'applied': False,
                'issues': []
            },
            'sentiment': {
                'expected': False,
                'applied': False,
                'issues': []
            },
            'trend': {
                'expected': False,
                'applied': False,
                'issues': []
            }
        }
        
        # Verificar se modificadores estão presentes nos breakdowns
        has_freshness = any(
            d.get('score_breakdown', {}).get('freshness_factor') is not None
            for d in decisions
        )
        has_sentiment = any(
            d.get('score_breakdown', {}).get('sentiment_boost') is not None
            for d in decisions
        )
        has_trend = any(
            d.get('score_breakdown', {}).get('trend_boost') is not None
            for d in decisions
        )
        
        issues['freshness']['applied'] = has_freshness
        issues['sentiment']['applied'] = has_sentiment
        issues['trend']['applied'] = has_trend
        
        # Verificar valores anômalos
        for decision in decisions:
            breakdown = decision.get('score_breakdown', {})
            post_id = decision.get('post_id', 'unknown')
            
            # Freshness: deve estar entre 0.0 e 1.0
            freshness = breakdown.get('freshness_factor')
            if freshness is not None:
                if freshness < 0.0 or freshness > 1.0:
                    issues['freshness']['issues'].append({
                        'post_id': post_id,
                        'value': freshness,
                        'problem': 'out_of_range',
                        'expected': '0.0 to 1.0'
                    })
            
            # Sentiment: deve ser >= 1.0 (boost multiplicativo)
            sentiment = breakdown.get('sentiment_boost')
            if sentiment is not None:
                if sentiment < 1.0:
                    issues['sentiment']['issues'].append({
                        'post_id': post_id,
                        'value': sentiment,
                        'problem': 'below_minimum',
                        'expected': '>= 1.0'
                    })
            
            # Trend: deve ser >= 1.0 (boost multiplicativo)
            trend = breakdown.get('trend_boost')
            if trend is not None:
                if trend < 1.0:
                    issues['trend']['issues'].append({
                        'post_id': post_id,
                        'value': trend,
                        'problem': 'below_minimum',
                        'expected': '>= 1.0'
                    })
        
        return issues
    
    def generate_report(self, analysis: Dict[str, Any]) -> str:
        """Gera um relatório em texto formatado."""
        lines = []
        lines.append("=" * 80)
        lines.append("ANÁLISE DE PROBLEMAS NOS RANKINGS")
        lines.append("=" * 80)
        lines.append("")
        
        lines.append(f"Sessão: {analysis.get('session_id', 'N/A')}")
        lines.append(f"Receita: {analysis.get('recipe_id', 'N/A')}")
        lines.append(f"Timestamp: {analysis.get('timestamp', 'N/A')}")
        lines.append("")
        
        # Estatísticas de Score Breakdown
        breakdown_stats = analysis.get('score_breakdown_stats', {})
        lines.append("─" * 80)
        lines.append("ESTATÍSTICAS DE SCORE BREAKDOWN")
        lines.append("─" * 80)
        lines.append(f"Total de decisões: {breakdown_stats.get('total', 0)}")
        lines.append(f"Com freshness_factor: {breakdown_stats.get('has_freshness', 0)} ({breakdown_stats.get('has_freshness', 0) / max(breakdown_stats.get('total', 1), 1) * 100:.1f}%)")
        lines.append(f"Com sentiment_boost: {breakdown_stats.get('has_sentiment', 0)} ({breakdown_stats.get('has_sentiment', 0) / max(breakdown_stats.get('total', 1), 1) * 100:.1f}%)")
        lines.append(f"Com trend_boost: {breakdown_stats.get('has_trend', 0)} ({breakdown_stats.get('has_trend', 0) / max(breakdown_stats.get('total', 1), 1) * 100:.1f}%)")
        lines.append("")
        
        if breakdown_stats.get('freshness_stats'):
            fs = breakdown_stats['freshness_stats']
            lines.append(f"Freshness Factor: min={fs['min']:.3f}, max={fs['max']:.3f}, avg={fs['avg']:.3f}, median={fs['median']:.3f}")
        
        if breakdown_stats.get('sentiment_stats'):
            ss = breakdown_stats['sentiment_stats']
            lines.append(f"Sentiment Boost: min={ss['min']:.3f}, max={ss['max']:.3f}, avg={ss['avg']:.3f}, median={ss['median']:.3f}")
        
        if breakdown_stats.get('trend_stats'):
            ts = breakdown_stats['trend_stats']
            lines.append(f"Trend Boost: min={ts['min']:.3f}, max={ts['max']:.3f}, avg={ts['avg']:.3f}, median={ts['median']:.3f}")
        
        lines.append("")
        bs = breakdown_stats.get('base_stats', {})
        fs = breakdown_stats.get('final_stats', {})
        lines.append(f"Base Score: min={bs.get('min', 0):.2f}, max={bs.get('max', 0):.2f}, avg={bs.get('avg', 0):.2f}")
        lines.append(f"Final Score: min={fs.get('min', 0):.2f}, max={fs.get('max', 0):.2f}, avg={fs.get('avg', 0):.2f}")
        lines.append("")
        
        # Problemas de Ranking
        ranking_issues = analysis.get('ranking_issues', [])
        if ranking_issues:
            lines.append("─" * 80)
            lines.append("PROBLEMAS DE RANKING")
            lines.append("─" * 80)
            for issue in ranking_issues:
                if issue['type'] == 'ranking_order':
                    lines.append(f"⚠️  [ALTA] Rank {issue['rank']} tem score menor que rank {issue['next_rank']}")
                    lines.append(f"   Post {issue['post_id'][:8]}...: score {issue['score']:.2f}")
                    lines.append(f"   Post {issue['next_post_id'][:8]}...: score {issue['next_score']:.2f}")
                elif issue['type'] == 'tie_breaker_group':
                    lines.append(f"ℹ️  [INFO] Grupo de scores idênticos: {issue['count']} posts com score {issue['score']:.4f}")
                    lines.append(f"   Ranks: {issue['ranks']} (Verificar tie-breakers)")
                elif issue['type'] == 'too_many_zeros':
                    lines.append(f"⚠️  [ALTA] Muitos scores zero: {issue['count']} ({issue['percentage']:.1f}%)")
                lines.append("")
        else:
            lines.append("✓ Nenhum problema de ranking detectado")
            lines.append("")
        
        # Problemas de Modificadores
        modifier_issues = analysis.get('modifier_issues', {})
        lines.append("─" * 80)
        lines.append("ANÁLISE DE MODIFICADORES")
        lines.append("─" * 80)
        
        for mod_type, mod_data in modifier_issues.items():
            applied = mod_data.get('applied', False)
            status = "✓ Aplicado" if applied else "✗ Não aplicado"
            lines.append(f"{mod_type.capitalize()}: {status}")
            
            if mod_data.get('issues'):
                for issue in mod_data['issues']:
                    lines.append(f"  ⚠️  Post {issue['post_id'][:8]}...: {issue['problem']}")
                    lines.append(f"     Valor: {issue['value']}, Esperado: {issue['expected']}")
            lines.append("")
        
        return "\n".join(lines)


def main():
    analyzer = RankingIssueAnalyzer()
    
    # Tentar carregar o arquivo mais recente
    latest_file = "recipe_decisions_latest.json"
    if not os.path.exists(latest_file):
        print(f"❌ Arquivo {latest_file} não encontrado")
        print("Tentando carregar do diretório feed_chef_logs...")
        
        log_dir = "feed_chef_logs"
        if not os.path.exists(log_dir):
            print(f"❌ Diretório {log_dir} não encontrado")
            return 1
        
        # Encontrar o arquivo mais recente
        files = [f for f in os.listdir(log_dir) if f.endswith('.json')]
        if not files:
            print(f"❌ Nenhum arquivo JSON encontrado em {log_dir}")
            return 1
        
        files.sort(key=lambda x: os.path.getmtime(os.path.join(log_dir, x)), reverse=True)
        latest_file = os.path.join(log_dir, files[0])
        print(f"📁 Usando arquivo mais recente: {files[0]}")
    
    try:
        with open(latest_file, 'r', encoding='utf-8') as f:
            session_data = json.load(f)
        
        print(f"📊 Analisando sessão: {session_data.get('session_id', 'N/A')}")
        print("")
        
        analysis = analyzer.analyze_session(session_data)
        report = analyzer.generate_report(analysis)
        
        print(report)
        
        # Salvar relatório
        report_file = "ranking_issues_report.txt"
        with open(report_file, 'w', encoding='utf-8') as f:
            f.write(report)
        
        print("─" * 80)
        print(f"📄 Relatório salvo em: {report_file}")
        
        # Resumo executivo
        print("")
        print("=" * 80)
        print("RESUMO EXECUTIVO")
        print("=" * 80)
        
        breakdown_stats = analysis.get('score_breakdown_stats', {})
        total = breakdown_stats.get('total', 0)
        
        if total > 0:
            freshness_pct = (breakdown_stats.get('has_freshness', 0) / total) * 100
            sentiment_pct = (breakdown_stats.get('has_sentiment', 0) / total) * 100
            trend_pct = (breakdown_stats.get('has_trend', 0) / total) * 100
            
            print(f"Freshness aplicado: {freshness_pct:.1f}% dos posts")
            print(f"Sentiment aplicado: {sentiment_pct:.1f}% dos posts")
            print(f"Trend aplicado: {trend_pct:.1f}% dos posts")
            print("")
            
            if freshness_pct == 0:
                print("⚠️  PROBLEMA: Freshness não está sendo aplicado!")
            if sentiment_pct == 0:
                print("⚠️  PROBLEMA: Sentiment não está sendo aplicado!")
            if trend_pct == 0:
                print("⚠️  PROBLEMA: Trend não está sendo aplicado!")
        
        ranking_issues = analysis.get('ranking_issues', [])
        if ranking_issues:
            high_severity = [i for i in ranking_issues if i.get('severity') == 'high']
            if high_severity:
                print(f"⚠️  {len(high_severity)} problema(s) de ALTA severidade encontrado(s)")
        
        return 0
        
    except json.JSONDecodeError as e:
        print(f"❌ Erro ao decodificar JSON: {e}")
        return 1
    except Exception as e:
        print(f"❌ Erro inesperado: {e}")
        import traceback
        traceback.print_exc()
        return 1


if __name__ == "__main__":
    sys.exit(main())

