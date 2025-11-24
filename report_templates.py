#!/usr/bin/env python3
"""
Gera relatórios HTML e PDF das avaliações de receitas
"""

import json
from pathlib import Path
from typing import Dict, Any, Optional
from datetime import datetime
from jinja2 import Environment, FileSystemLoader, select_autoescape

from report_charts import (
    generate_rejection_reasons_data,
    generate_score_distribution_data
)


class ReportGenerator:
    """Gera relatórios HTML e PDF"""
    
    def __init__(self, template_dir: Optional[str] = None):
        """
        Inicializa o gerador de relatórios
        
        Args:
            template_dir: Diretório com templates (padrão: ./templates)
        """
        if template_dir is None:
            template_dir = str(Path(__file__).parent / 'templates')
        
        self.template_dir = Path(template_dir)
        self.env = Environment(
            loader=FileSystemLoader(str(self.template_dir)),
            autoescape=select_autoescape(['html', 'xml'])
        )
    
    def _prepare_template_data(self, metrics: Dict[str, Any]) -> Dict[str, Any]:
        """Prepara dados para o template"""
        stages = metrics.get('stages', {})
        pantry = stages.get('pantry', {})
        diet = stages.get('diet', {})
        kitchen = stages.get('kitchen', {})
        overall = metrics.get('overall_score', {})
        simulation = metrics.get('simulation', {})
        
        data = {
            'recipe_id': metrics.get('recipe_id', 'unknown'),
            'recipe_name': metrics.get('recipe_name', 'Unnamed'),
            'evaluation_date': metrics.get('evaluation_date', datetime.now().isoformat()),
            'data_source': metrics.get('data_source', 'simulation'),
            
            # Overall score
            'overall_score': overall.get('overall', 0),
            'overall_score_percent': int(overall.get('overall', 0) * 100),
            'complexity_score': round(overall.get('components', {}).get('complexity', 0), 2),
            'filtering_score': round(overall.get('components', {}).get('filtering', 0), 2),
            'algorithm_score': round(overall.get('components', {}).get('algorithm', 0), 2),
            
            # Pantry
            'pantry_scope': pantry.get('scope', 'unknown'),
            'pantry_hashtags_include_count': pantry.get('hashtags_include_count', 0),
            'pantry_hashtags_exclude_count': pantry.get('hashtags_exclude_count', 0),
            'pantry_complexity': pantry.get('complexity_score', 0),
            'pantry_api_calls': pantry.get('estimated_api_calls', 0),
            'pantry_coverage': pantry.get('coverage', 'Unknown'),
            'pantry_hashtags_include': pantry.get('hashtags_include', []),
            
            # Diet
            'diet_severity': diet.get('filter_severity', 0),
            'diet_filter_rate': round(diet.get('estimated_filter_rate', 0) * 100, 1),
            'diet_must_have_alt_text': diet.get('must_have_alt_text', False),
            'diet_no_sensitive_media': diet.get('no_sensitive_media', False),
            'diet_keyword_count': diet.get('keyword_blocklist_count', 0),
            'diet_keywords': diet.get('keyword_blocklist', []),
            
            # Kitchen
            'kitchen_base_sort': kitchen.get('base_sort', 'score'),
            'kitchen_aggressiveness': kitchen.get('algorithm_aggressiveness', 0),
            'kitchen_modifiers_count': kitchen.get('modifiers_count', 0),
            'kitchen_heat_threshold': kitchen.get('heat_threshold'),
            'kitchen_freshness_decay': kitchen.get('freshness_decay_minutes'),
        }
        
        # Simulation data
        if simulation and 'initial_posts' in simulation:
            data.update({
                'simulation_initial': simulation.get('initial_posts', 0),
                'simulation_after_pantry': simulation.get('after_pantry', 0),
                'simulation_after_diet': simulation.get('after_diet', 0),
                'simulation_after_kitchen': simulation.get('after_kitchen', 0),
                'simulation_diet_rate': round(simulation.get('diet_filter_rate', 0), 1),
                'simulation_kitchen_rate': round(simulation.get('kitchen_filter_rate', 0), 1),
                'simulation_overall_rate': round(simulation.get('overall_filter_rate', 0), 1),
            })
            
            # Rejection reasons
            rejections = simulation.get('diet_rejection_reasons', {})
            if rejections:
                rejection_data = generate_rejection_reasons_data(metrics)
                if rejection_data:
                    data['diet_rejections'] = True
                    data['diet_rejection_labels'] = json.dumps(rejection_data['labels'])
                    data['diet_rejection_values'] = json.dumps(rejection_data['values'])
            
            # Score stats
            score_stats = simulation.get('score_stats')
            if score_stats:
                data['score_stats'] = {
                    'min': round(score_stats.get('min', 0), 2),
                    'p25': round(score_stats.get('p50', 0) * 0.25, 2),  # Aproximação
                    'p50': round(score_stats.get('p50', 0), 2),
                    'p75': round(score_stats.get('p75', 0), 2),
                    'p90': round(score_stats.get('p90', 0), 2),
                    'max': round(score_stats.get('max', 0), 2),
                }
        
        return data
    
    def generate_html_simple(self, metrics: Dict[str, Any], output_path: str) -> str:
        """
        Gera relatório HTML simples
        
        Args:
            metrics: Métricas da receita
            output_path: Caminho para salvar o HTML
        
        Returns:
            Caminho do arquivo gerado
        """
        template = self.env.get_template('report_simple.html')
        data = self._prepare_template_data(metrics)
        
        html_content = template.render(**data)
        
        output_file = Path(output_path)
        output_file.parent.mkdir(parents=True, exist_ok=True)
        
        with open(output_file, 'w', encoding='utf-8') as f:
            f.write(html_content)
        
        # Copia CSS se necessário
        css_file = output_file.parent / 'report.css'
        if not css_file.exists():
            template_css = self.template_dir / 'report.css'
            if template_css.exists():
                import shutil
                shutil.copy(template_css, css_file)
        
        return str(output_file)
    
    def generate_html_detailed(self, metrics: Dict[str, Any], output_path: str) -> str:
        """
        Gera relatório HTML detalhado com gráficos
        
        Args:
            metrics: Métricas da receita
            output_path: Caminho para salvar o HTML
        
        Returns:
            Caminho do arquivo gerado
        """
        template = self.env.get_template('report_detailed.html')
        data = self._prepare_template_data(metrics)
        
        html_content = template.render(**data)
        
        output_file = Path(output_path)
        output_file.parent.mkdir(parents=True, exist_ok=True)
        
        with open(output_file, 'w', encoding='utf-8') as f:
            f.write(html_content)
        
        # Copia CSS se necessário
        css_file = output_file.parent / 'report.css'
        if not css_file.exists():
            template_css = self.template_dir / 'report.css'
            if template_css.exists():
                import shutil
                shutil.copy(template_css, css_file)
        
        return str(output_file)
    
    def generate_pdf(self, html_path: str, output_path: str) -> str:
        """
        Gera PDF a partir de HTML
        
        Args:
            html_path: Caminho do arquivo HTML
            output_path: Caminho para salvar o PDF
        
        Returns:
            Caminho do arquivo gerado
        
        Raises:
            ImportError: Se weasyprint não estiver instalado
        """
        try:
            from weasyprint import HTML
        except ImportError:
            raise ImportError(
                "weasyprint não está instalado. Instale com: pip install weasyprint"
            )
        
        html_file = Path(html_path)
        if not html_file.exists():
            raise FileNotFoundError(f"Arquivo HTML não encontrado: {html_path}")
        
        pdf_file = Path(output_path)
        pdf_file.parent.mkdir(parents=True, exist_ok=True)
        
        HTML(filename=str(html_file)).write_pdf(str(pdf_file))
        
        return str(pdf_file)

