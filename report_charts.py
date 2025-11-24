#!/usr/bin/env python3
"""
Gera dados para gráficos nos relatórios
"""

from typing import List, Dict, Any, Optional
import json


def generate_score_chart_data(recipes: List[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Gera dados para gráfico de barras de scores
    
    Args:
        recipes: Lista de receitas com métricas
    
    Returns:
        Dados formatados para Chart.js
    """
    labels = [r.get('recipe_name', 'Unnamed') for r in recipes]
    scores = [r.get('overall_score', {}).get('overall', 0) for r in recipes]
    
    return {
        'labels': labels,
        'datasets': [{
            'label': 'Score Geral',
            'data': scores,
            'backgroundColor': '#3498db'
        }]
    }


def generate_filter_rate_chart_data(metrics: Dict[str, Any]) -> Dict[str, Any]:
    """
    Gera dados para gráfico de taxa de filtragem
    
    Args:
        metrics: Métricas de uma receita
    
    Returns:
        Dados formatados para Chart.js
    """
    simulation = metrics.get('simulation', {})
    
    if not simulation or 'initial_posts' not in simulation:
        return None
    
    stages = ['Pantry', 'Diet', 'Kitchen']
    counts = [
        simulation.get('after_pantry', 0),
        simulation.get('after_diet', 0),
        simulation.get('after_kitchen', 0)
    ]
    
    return {
        'labels': stages,
        'datasets': [{
            'label': 'Posts',
            'data': counts,
            'backgroundColor': ['#3498db', '#e74c3c', '#2ecc71']
        }]
    }


def generate_comparison_chart_data(comparison_data: Dict[str, Any]) -> Dict[str, Any]:
    """
    Gera dados para gráfico de comparação entre receitas
    
    Args:
        comparison_data: Dados de comparação
    
    Returns:
        Dados formatados para Chart.js
    """
    recipes = comparison_data.get('recipes', [])
    
    labels = [r.get('recipe_name', 'Unnamed') for r in recipes]
    
    complexity = [r.get('stages', {}).get('pantry', {}).get('complexity_score', 0) for r in recipes]
    filtering = [r.get('stages', {}).get('diet', {}).get('filter_severity', 0) for r in recipes]
    algorithm = [r.get('stages', {}).get('kitchen', {}).get('algorithm_aggressiveness', 0) for r in recipes]
    
    return {
        'labels': labels,
        'datasets': [
            {
                'label': 'Complexidade',
                'data': complexity,
                'backgroundColor': '#3498db'
            },
            {
                'label': 'Filtragem',
                'data': filtering,
                'backgroundColor': '#e74c3c'
            },
            {
                'label': 'Algoritmo',
                'data': algorithm,
                'backgroundColor': '#2ecc71'
            }
        ]
    }


def generate_rejection_reasons_data(metrics: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """
    Gera dados para gráfico de razões de rejeição
    
    Args:
        metrics: Métricas de uma receita
    
    Returns:
        Dados formatados para Chart.js ou None
    """
    simulation = metrics.get('simulation', {})
    rejections = simulation.get('diet_rejection_reasons', {})
    
    if not rejections:
        return None
    
    labels = list(rejections.keys())
    values = list(rejections.values())
    
    return {
        'labels': labels,
        'values': values
    }


def generate_score_distribution_data(score_stats: Dict[str, float]) -> Dict[str, Any]:
    """
    Gera dados para gráfico de distribuição de scores
    
    Args:
        score_stats: Estatísticas de scores
    
    Returns:
        Dados formatados para Chart.js
    """
    percentiles = ['Min', 'P25', 'P50', 'P75', 'P90', 'Max']
    values = [
        score_stats.get('min', 0),
        score_stats.get('p25', 0),
        score_stats.get('p50', 0),
        score_stats.get('p75', 0),
        score_stats.get('p90', 0),
        score_stats.get('max', 0)
    ]
    
    return {
        'labels': percentiles,
        'values': values
    }

