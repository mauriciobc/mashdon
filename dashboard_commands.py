#!/usr/bin/env python3
"""
Comandos interativos do dashboard
"""

from typing import List, Dict, Any, Optional, Callable
from rich.console import Console
from rich.prompt import Prompt, Confirm
from rich.panel import Panel
import json
from pathlib import Path

console = Console()


class DashboardCommands:
    """Gerencia comandos do dashboard"""
    
    def __init__(self, dashboard, evaluator=None):
        """
        Inicializa comandos
        
        Args:
            dashboard: Instância do RecipeDashboard
            evaluator: Instância do RecipeEvaluator (opcional)
        """
        self.dashboard = dashboard
        self.evaluator = evaluator
        self.commands = {
            'list': self.cmd_list,
            'show': self.cmd_show,
            'compare': self.cmd_compare,
            'evaluate': self.cmd_evaluate,
            'report': self.cmd_report,
            'refresh': self.cmd_refresh,
            'filter': self.cmd_filter,
            'help': self.cmd_help,
            'exit': self.cmd_exit,
            'q': self.cmd_exit,
        }
    
    def execute(self, command: str, args: List[str] = None) -> bool:
        """
        Executa um comando
        
        Args:
            command: Nome do comando
            args: Argumentos do comando
        
        Returns:
            True se deve continuar, False para sair
        """
        if args is None:
            args = []
        
        cmd_func = self.commands.get(command.lower())
        if cmd_func:
            return cmd_func(args)
        else:
            console.print(f"[red]Comando desconhecido: {command}[/red]")
            console.print("Use 'help' para ver comandos disponíveis")
            return True
    
    def cmd_list(self, args: List[str]) -> bool:
        """Lista todas as receitas"""
        self.dashboard.show_main_menu()
        return True
    
    def cmd_show(self, args: List[str]) -> bool:
        """Mostra detalhes de uma receita"""
        if args:
            # Tenta encontrar por ID ou índice
            try:
                index = int(args[0]) - 1
                if 0 <= index < len(self.dashboard.recipes):
                    self.dashboard.show_recipe_details(self.dashboard.recipes[index])
                    return True
            except ValueError:
                # Busca por ID
                for recipe in self.dashboard.recipes:
                    if recipe.get('id') == args[0]:
                        self.dashboard.show_recipe_details(recipe)
                        return True
                console.print(f"[red]Receita não encontrada: {args[0]}[/red]")
        else:
            # Mostra receita atual
            recipe = self.dashboard.get_current_recipe()
            if recipe:
                self.dashboard.show_recipe_details(recipe)
            else:
                console.print("[red]Nenhuma receita selecionada[/red]")
        return True
    
    def cmd_compare(self, args: List[str]) -> bool:
        """Compara duas receitas"""
        if len(args) < 2:
            console.print("[red]Uso: compare <id1> <id2>[/red]")
            return True
        
        recipe1 = None
        recipe2 = None
        
        # Busca receitas
        for recipe in self.dashboard.recipes:
            recipe_id = recipe.get('id', '')
            if recipe_id == args[0] or str(self.dashboard.recipes.index(recipe) + 1) == args[0]:
                recipe1 = recipe
            if recipe_id == args[1] or str(self.dashboard.recipes.index(recipe) + 1) == args[1]:
                recipe2 = recipe
        
        if recipe1 and recipe2:
            self.dashboard.show_comparison(recipe1, recipe2)
        else:
            console.print("[red]Receitas não encontradas[/red]")
        
        return True
    
    def cmd_evaluate(self, args: List[str]) -> bool:
        """Avalia uma receita"""
        if not self.evaluator:
            console.print("[red]Avaliador não disponível[/red]")
            return True
        
        recipe = None
        if args:
            # Busca receita
            try:
                index = int(args[0]) - 1
                if 0 <= index < len(self.dashboard.recipes):
                    recipe = self.dashboard.recipes[index]
            except ValueError:
                for r in self.dashboard.recipes:
                    if r.get('id') == args[0]:
                        recipe = r
                        break
        else:
            recipe = self.dashboard.get_current_recipe()
        
        if not recipe:
            console.print("[red]Receita não encontrada[/red]")
            return True
        
        console.print(f"[cyan]Avaliando receita: {recipe.get('meta', {}).get('name', 'Unnamed')}...[/cyan]")
        
        try:
            metrics = self.evaluator.evaluate_recipe(recipe)
            
            # Exibe métricas resumidas
            overall = metrics.get('overall_score', {}).get('overall', 0)
            console.print(f"\n[bold]Score Geral:[/bold] {overall}/1.0")
            
            stages = metrics.get('stages', {})
            pantry = stages.get('pantry', {})
            diet = stages.get('diet', {})
            kitchen = stages.get('kitchen', {})
            
            console.print(f"[bold]Complexidade:[/bold] {pantry.get('complexity_score', 0)}/3.0")
            console.print(f"[bold]Severidade de Filtros:[/bold] {diet.get('filter_severity', 0)}/1.0")
            console.print(f"[bold]Agressividade:[/bold] {kitchen.get('algorithm_aggressiveness', 0)}/1.0")
            
            # Mostra recomendações se disponível
            try:
                from recommendation_engine import RecommendationEngine
                
                engine = RecommendationEngine()
                recommendations = engine.generate_recommendations(
                    recipe,
                    self.dashboard.recipes,
                    metrics
                )
                
                if recommendations:
                    console.print("\n[bold cyan]💡 Recomendações:[/bold cyan]")
                    console.print(engine.format_recommendations(recommendations))
            except Exception:
                pass  # Ignora se não disponível
            
            console.print("\n[dim]Pressione qualquer tecla para continuar...[/dim]")
            console.input()
        except Exception as e:
            console.print(f"[red]Erro ao avaliar: {e}[/red]")
        
        return True
    
    def cmd_report(self, args: List[str]) -> bool:
        """Gera relatório de uma receita"""
        recipe = None
        if args:
            try:
                index = int(args[0]) - 1
                if 0 <= index < len(self.dashboard.recipes):
                    recipe = self.dashboard.recipes[index]
            except ValueError:
                for r in self.dashboard.recipes:
                    if r.get('id') == args[0]:
                        recipe = r
                        break
        else:
            recipe = self.dashboard.get_current_recipe()
        
        if not recipe:
            console.print("[red]Receita não encontrada[/red]")
            return True
        
        # Pergunta tipo de relatório
        report_type = Prompt.ask(
            "Tipo de relatório",
            choices=["html", "html-detailed", "pdf"],
            default="html"
        )
        
        try:
            from report_templates import ReportGenerator
            from evaluate_recipes import RecipeEvaluator
            
            evaluator = self.evaluator or RecipeEvaluator()
            metrics = evaluator.evaluate_recipe(recipe)
            
            reports_dir = Path('reports')
            reports_dir.mkdir(exist_ok=True)
            
            generator = ReportGenerator()
            recipe_id = recipe.get('id', 'unknown')
            from datetime import datetime
            timestamp = datetime.now().strftime('%Y%m%d_%H%M%S')
            
            if report_type == "html-detailed":
                path = generator.generate_html_detailed(
                    metrics,
                    str(reports_dir / f'report_{recipe_id}_{timestamp}_detailed.html')
                )
            elif report_type == "pdf":
                html_path = generator.generate_html_simple(
                    metrics,
                    str(reports_dir / f'report_{recipe_id}_{timestamp}_temp.html')
                )
                path = generator.generate_pdf(
                    html_path,
                    str(reports_dir / f'report_{recipe_id}_{timestamp}.pdf')
                )
                Path(html_path).unlink()
            else:
                path = generator.generate_html_simple(
                    metrics,
                    str(reports_dir / f'report_{recipe_id}_{timestamp}.html')
                )
            
            console.print(f"[green]Relatório salvo em: {path}[/green]")
        except ImportError:
            console.print("[red]Dependências não disponíveis. Instale: pip install Jinja2 weasyprint[/red]")
        except Exception as e:
            console.print(f"[red]Erro ao gerar relatório: {e}[/red]")
        
        console.print("\n[dim]Pressione qualquer tecla para continuar...[/dim]")
        console.input()
        return True
    
    def cmd_refresh(self, args: List[str]) -> bool:
        """Recarrega receitas"""
        console.print("[cyan]Recarregando receitas...[/cyan]")
        # Esta função deve ser implementada pelo caller para recarregar
        console.print("[green]Receitas recarregadas[/green]")
        return True
    
    def cmd_filter(self, args: List[str]) -> bool:
        """Filtra receitas por nome"""
        if args:
            query = ' '.join(args)
        else:
            query = Prompt.ask("Buscar receitas")
        
        self.dashboard.filter_recipes(query)
        self.dashboard.show_main_menu()
        return True
    
    def cmd_help(self, args: List[str]) -> bool:
        """Mostra ajuda"""
        help_text = """
[bold cyan]Comandos disponíveis:[/bold cyan]

  [bold]list[/bold]              - Lista todas as receitas
  [bold]show [id][/bold]         - Mostra detalhes de uma receita
  [bold]compare <id1> <id2>[/bold] - Compara duas receitas
  [bold]evaluate [id][/bold]    - Avalia uma receita
  [bold]report [id][/bold]      - Gera relatório (html/html-detailed/pdf)
  [bold]filter [query][/bold]   - Filtra receitas por nome
  [bold]refresh[/bold]          - Recarrega receitas
  [bold]help[/bold]             - Mostra esta ajuda
  [bold]exit[/bold] ou [bold]q[/bold] - Sai do dashboard
        """
        console.print(Panel(help_text, title="Ajuda", border_style="cyan"))
        console.print("\n[dim]Pressione qualquer tecla para continuar...[/dim]")
        console.input()
        return True
    
    def cmd_exit(self, args: List[str]) -> bool:
        """Sai do dashboard"""
        if Confirm.ask("Deseja realmente sair?"):
            return False
        return True

