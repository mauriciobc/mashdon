#!/usr/bin/env python3
"""
Analisador de melhorias para algoritmos baseado em métricas de qualidade
"""

from typing import Dict, Any, List
from toot_quality_metrics import TootQualityMetrics


class AlgorithmImprovementAnalyzer:
    """Analisa resultados e sugere melhorias específicas para algoritmos"""
    
    def analyze_and_suggest_improvements(self, recipe: Dict[str, Any],
                                        quality_metrics: Dict[str, Any]) -> Dict[str, Any]:
        """
        Analisa métricas e sugere melhorias específicas
        
        Args:
            recipe: Receita atual
            quality_metrics: Métricas de qualidade dos toots
        
        Returns:
            Análise completa com sugestões de melhoria
        """
        if not quality_metrics:
            return {
                'status': 'no_data',
                'message': 'Nenhuma métrica de qualidade disponível'
            }
        
        kitchen_metrics = quality_metrics.get('kitchen', {})
        recipe_score = quality_metrics.get('recipe_quality_score', 0)
        
        analysis = {
            'current_state': self._analyze_current_state(kitchen_metrics, recipe_score),
            'issues': self._identify_issues(kitchen_metrics, recipe),
            'improvements': self._suggest_improvements(kitchen_metrics, recipe),
            'expected_impact': self._estimate_impact(quality_metrics, recipe)
        }
        
        return analysis
    
    def _analyze_current_state(self, metrics: Dict[str, Any],
                             recipe_score: float) -> Dict[str, Any]:
        """Analisa estado atual"""
        distribution = metrics.get('quality_distribution', {})
        total = metrics.get('total_toots', 0)
        
        if total == 0:
            return {'status': 'empty', 'message': 'Nenhum toot processado'}
        
        low_pct = (distribution.get('low', 0) / total) * 100
        high_pct = ((distribution.get('high', 0) + distribution.get('very_high', 0)) / total) * 100
        
        # Classifica estado
        if recipe_score >= 0.7:
            status = 'excellent'
            message = 'Receita está funcionando muito bem'
        elif recipe_score >= 0.5:
            status = 'good'
            message = 'Receita está funcionando bem, mas pode melhorar'
        elif recipe_score >= 0.3:
            status = 'moderate'
            message = 'Receita precisa de ajustes'
        else:
            status = 'poor'
            message = 'Receita precisa de melhorias significativas'
        
        return {
            'status': status,
            'message': message,
            'recipe_score': recipe_score,
            'low_quality_percentage': low_pct,
            'high_quality_percentage': high_pct,
            'total_toots': total
        }
    
    def _identify_issues(self, metrics: Dict[str, Any],
                        recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Identifica problemas específicos"""
        issues = []
        
        distribution = metrics.get('quality_distribution', {})
        total = metrics.get('total_toots', 0)
        avg_quality = metrics.get('avg_quality_score', 0)
        validity_rate = metrics.get('validity_rate', 100)
        
        if total == 0:
            return issues
        
        low_pct = (distribution.get('low', 0) / total) * 100
        
        # Issue 1: Muitos toots de baixa qualidade
        if low_pct > 80:
            issues.append({
                'type': 'too_many_low_quality',
                'severity': 'high',
                'description': f'{low_pct:.1f}% dos toots estão na categoria "Baixa"',
                'root_cause': 'Heat threshold muito baixo ou algoritmo não está filtrando efetivamente',
                'affected_toots': distribution.get('low', 0)
            })
        
        # Issue 2: Scores zerados (freshness muito agressivo)
        if avg_quality == 0:
            has_freshness = any(
                m.get('type') == 'freshness' 
                for m in recipe.get('kitchen', {}).get('modifiers', [])
            )
            if has_freshness:
                issues.append({
                    'type': 'zero_scores',
                    'severity': 'high',
                    'description': 'Todos os scores estão zerados',
                    'root_cause': 'Freshness decay está penalizando demais posts muito recentes',
                    'affected_toots': total
                })
        
        # Issue 3: Poucos toots de alta qualidade
        high_quality = distribution.get('high', 0) + distribution.get('very_high', 0)
        if high_quality < total * 0.1 and total > 20:
            issues.append({
                'type': 'few_high_quality',
                'severity': 'medium',
                'description': f'Apenas {high_quality} toots ({high_quality/total*100:.1f}%) são de alta qualidade',
                'root_cause': 'Heat threshold pode estar muito baixo ou scope muito amplo',
                'affected_toots': total - high_quality
            })
        
        # Issue 4: Taxa de validade baixa
        if validity_rate < 90:
            issues.append({
                'type': 'low_validity',
                'severity': 'high',
                'description': f'Apenas {validity_rate:.1f}% dos toots são válidos',
                'root_cause': 'Critérios do Pantry ou Diet estão muito restritivos',
                'affected_toots': total - metrics.get('valid_toots', 0)
            })
        
        return issues
    
    def _suggest_improvements(self, metrics: Dict[str, Any],
                             recipe: Dict[str, Any]) -> List[Dict[str, Any]]:
        """Sugere melhorias específicas"""
        improvements = []
        
        distribution = metrics.get('quality_distribution', {})
        total = metrics.get('total_toots', 0)
        avg_quality = metrics.get('avg_quality_score', 0)
        
        if total == 0:
            return improvements
        
        low_pct = (distribution.get('low', 0) / total) * 100
        heat_threshold = self._get_heat_threshold(recipe)
        has_freshness = self._has_freshness_modifier(recipe)
        freshness_decay = self._get_freshness_decay(recipe)
        
        # Melhoria 1: Aumentar heat threshold se muitos toots baixos
        if low_pct > 80 and heat_threshold:
            new_threshold = min(heat_threshold + 20, 90)
            improvements.append({
                'action': 'increase_heat_threshold',
                'current_value': heat_threshold,
                'suggested_value': new_threshold,
                'reason': f'Reduziria toots de baixa qualidade de {low_pct:.1f}% para ~{(low_pct * 0.6):.1f}%',
                'expected_impact': 'high',
                'implementation': f"Modificar heat threshold de {heat_threshold}% para {new_threshold}%"
            })
        
        # Melhoria 2: Ajustar freshness se scores zerados
        if avg_quality == 0 and has_freshness and freshness_decay:
            new_decay = freshness_decay * 2
            improvements.append({
                'action': 'increase_freshness_decay',
                'current_value': freshness_decay,
                'suggested_value': new_decay,
                'reason': 'Permite que posts tenham tempo de acumular engajamento antes de decair',
                'expected_impact': 'high',
                'implementation': f"Aumentar decay_minutes de {freshness_decay} para {new_decay} minutos"
            })
        
        # Melhoria 3: Adicionar hashtags se scope muito amplo
        pantry = recipe.get('pantry', {})
        if pantry.get('scope') == 'federated' and not pantry.get('hashtags_include'):
            improvements.append({
                'action': 'add_specific_hashtags',
                'current_value': 'Nenhuma hashtag',
                'suggested_value': '2-3 hashtags específicas',
                'reason': 'Scope federado sem hashtags é muito amplo e traz conteúdo genérico',
                'expected_impact': 'medium',
                'implementation': 'Adicionar hashtags relevantes ao tópico desejado'
            })
        
        # Melhoria 4: Mudar para ordenação cronológica se scores muito baixos
        kitchen = recipe.get('kitchen', {})
        if avg_quality < 5 and kitchen.get('base_sort') == 'score':
            improvements.append({
                'action': 'switch_to_chronological',
                'current_value': 'score',
                'suggested_value': 'chronological',
                'reason': 'Para conteúdo muito recente sem engajamento, cronológico pode ser melhor',
                'expected_impact': 'medium',
                'implementation': 'Mudar base_sort de "score" para "chronological"'
            })
        
        return improvements
    
    def _estimate_impact(self, metrics: Dict[str, Any],
                        recipe: Dict[str, Any]) -> Dict[str, Any]:
        """Estima impacto das melhorias sugeridas"""
        # Pega score da receita das métricas de qualidade, não das métricas gerais
        quality_metrics = metrics if 'recipe_quality_score' in metrics else {}
        current_score = quality_metrics.get('recipe_quality_score', 0)
        
        # Se não encontrou, tenta pegar do kitchen
        if current_score == 0:
            kitchen = quality_metrics.get('kitchen', {})
            if not kitchen:
                kitchen = metrics.get('kitchen', {})
            # Calcula score aproximado se não tiver
            if kitchen:
                validity_rate = kitchen.get('validity_rate', 100) / 100.0
                avg_quality = min(kitchen.get('avg_quality_score', 0) / 100.0, 1.0)
                relevance = kitchen.get('avg_relevance_score', 0)
                current_score = (validity_rate * 0.4 + avg_quality * 0.35 + relevance * 0.25)
        
        distribution = quality_metrics.get('kitchen', {}).get('quality_distribution', {})
        if not distribution:
            distribution = metrics.get('quality_distribution', {})
        total = quality_metrics.get('kitchen', {}).get('total_toots', 0)
        if total == 0:
            total = metrics.get('total_toots', 0)
        
        if total == 0:
            return {'estimated_improvement': 0, 'confidence': 'low'}
        
        low_pct = (distribution.get('low', 0) / total) * 100
        
        # Estima melhoria baseado em problemas identificados
        estimated_improvement = 0.0
        
        # Se muitos toots baixos, aumentar threshold pode melhorar 20-30%
        if low_pct > 80:
            estimated_improvement += 0.25
        
        # Se scores zerados, ajustar freshness pode melhorar 15-20%
        if metrics.get('avg_quality_score', 0) == 0:
            estimated_improvement += 0.18
        
        # Score estimado após melhorias
        estimated_score = min(current_score + estimated_improvement, 1.0)
        
        return {
            'current_score': current_score,
            'estimated_score': estimated_score,
            'estimated_improvement': estimated_improvement,
            'confidence': 'medium' if estimated_improvement > 0.2 else 'low'
        }
    
    def _get_heat_threshold(self, recipe: Dict[str, Any]):
        """Obtém heat threshold"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'heat':
                return mod.get('percentile_threshold')
        return None
    
    def _has_freshness_modifier(self, recipe: Dict[str, Any]) -> bool:
        """Verifica se tem freshness"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        return any(m.get('type') == 'freshness' for m in modifiers)
    
    def _get_freshness_decay(self, recipe: Dict[str, Any]):
        """Obtém freshness decay"""
        modifiers = recipe.get('kitchen', {}).get('modifiers', [])
        for mod in modifiers:
            if mod.get('type') == 'freshness':
                return mod.get('decay_minutes')
        return None
    
    def generate_improvement_report(self, recipe: Dict[str, Any],
                                   quality_metrics: Dict[str, Any]) -> str:
        """Gera relatório de melhorias formatado"""
        analysis = self.analyze_and_suggest_improvements(recipe, quality_metrics)
        
        lines = []
        lines.append("=" * 80)
        lines.append("🔧 ANÁLISE DE MELHORIAS PARA O ALGORITMO")
        lines.append("=" * 80)
        lines.append("")
        
        # Estado atual
        current = analysis['current_state']
        lines.append(f"📊 Estado Atual: {current['message']}")
        lines.append(f"   Score de Qualidade: {current['recipe_score']:.3f}/1.0")
        lines.append(f"   Toots de Baixa Qualidade: {current['low_quality_percentage']:.1f}%")
        lines.append(f"   Toots de Alta Qualidade: {current['high_quality_percentage']:.1f}%")
        lines.append("")
        
        # Problemas identificados
        if analysis['issues']:
            lines.append("⚠️  PROBLEMAS IDENTIFICADOS:")
            lines.append("")
            for i, issue in enumerate(analysis['issues'], 1):
                severity_icon = {'high': '🔴', 'medium': '🟡', 'low': '🟢'}.get(issue['severity'], '⚪')
                lines.append(f"{severity_icon} [{i}] {issue['description']}")
                lines.append(f"   Causa: {issue['root_cause']}")
                lines.append(f"   Afeta: {issue['affected_toots']} toots")
                lines.append("")
        
        # Melhorias sugeridas
        if analysis['improvements']:
            lines.append("💡 MELHORIAS SUGERIDAS:")
            lines.append("")
            for i, improvement in enumerate(analysis['improvements'], 1):
                impact_icon = {'high': '🔥', 'medium': '⭐', 'low': '💡'}.get(improvement['expected_impact'], '💡')
                lines.append(f"{impact_icon} [{i}] {improvement['action'].replace('_', ' ').title()}")
                lines.append(f"   Atual: {improvement['current_value']}")
                lines.append(f"   Sugerido: {improvement['suggested_value']}")
                lines.append(f"   Razão: {improvement['reason']}")
                lines.append(f"   Como implementar: {improvement['implementation']}")
                lines.append("")
        
        # Impacto estimado
        impact = analysis['expected_impact']
        lines.append("📈 IMPACTO ESTIMADO:")
        lines.append(f"   Score Atual: {impact['current_score']:.3f}/1.0")
        lines.append(f"   Score Estimado: {impact['estimated_score']:.3f}/1.0")
        lines.append(f"   Melhoria Esperada: +{impact['estimated_improvement']*100:.1f}%")
        lines.append(f"   Confiança: {impact['confidence']}")
        lines.append("")
        lines.append("=" * 80)
        
        return '\n'.join(lines)

