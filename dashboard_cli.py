#!/usr/bin/env python3
"""
Dashboard CLI interativo para visualizar e gerenciar receitas
"""

from typing import List, Dict, Any, Optional
from rich.console import Console
from rich.table import Table
from rich.panel import Panel
from rich.layout import Layout
from rich.text import Text
from rich.prompt import Prompt, Confirm
from rich import box

console = Console()


class RecipeDashboard:
    """Dashboard CLI interativo para receitas"""
    
    def __init__(self, recipes: List[Dict[str, Any]]):
        """
        Inicializa o dashboard
        
        Args:
            recipes: Lista de receitas
        """
        self.recipes = recipes
        self.current_index = 0
        self.filtered_recipes = recipes.copy()
    
    def show_main_menu(self):
        """Exibe menu principal"""
        console.clear()
        console.print(Panel.fit(
            "[bold cyan]📊 Feed Chef Dashboard[/bold cyan]",
            border_style="cyan"
        ))
        console.print()
        
        # Lista de receitas
        table = Table(title="Receitas Disponíveis", box=box.ROUNDED)
        table.add_column("#", style="cyan", width=3)
        table.add_column("Nome", style="magenta")
        table.add_column("Scope", style="green")
        table.add_column("Hashtags", style="yellow")
        table.add_column("Filtros", style="red")
        
        for i, recipe in enumerate(self.filtered_recipes, 1):
            meta = recipe.get('meta', {})
            pantry = recipe.get('pantry', {})
            diet = recipe.get('diet', {})
            
            name = meta.get('name', 'Unnamed')
            scope = pantry.get('scope', 'unknown')
            hashtags = len(pantry.get('hashtags_include', []))
            filters = 'Sim' if diet.get('hard_filters', {}).get('must_have_alt_text') else 'Não'
            
            # Destaca receita atual
            if i - 1 == self.current_index:
                name = f"[bold]{name}[/bold]"
            
            table.add_row(
                str(i),
                name,
                scope,
                str(hashtags),
                filters
            )
        
        console.print(table)
        console.print()
        console.print("[dim]Use setas ↑↓ para navegar, Enter para selecionar, 'q' para sair[/dim]")
    
    def show_recipe_details(self, recipe: Dict[str, Any]):
        """Exibe detalhes de uma receita"""
        console.clear()
        
        meta = recipe.get('meta', {})
        pantry = recipe.get('pantry', {})
        diet = recipe.get('diet', {})
        kitchen = recipe.get('kitchen', {})
        
        # Header
        name = meta.get('name', 'Unnamed')
        icon = meta.get('icon', '📝')
        console.print(Panel.fit(
            f"{icon} [bold cyan]{name}[/bold cyan]",
            border_style="cyan"
        ))
        console.print()
        
        # Pantry
        pantry_panel = Panel(
            f"[bold]Scope:[/bold] {pantry.get('scope', 'unknown')}\n"
            f"[bold]Hashtags incluídas:[/bold] {', '.join(pantry.get('hashtags_include', [])) or 'Nenhuma'}\n"
            f"[bold]Hashtags excluídas:[/bold] {', '.join(pantry.get('hashtags_exclude', [])) or 'Nenhuma'}\n"
            f"[bold]Estratégia:[/bold] {pantry.get('fetch_strategy', 'mix')}",
            title="📦 Pantry",
            border_style="blue"
        )
        console.print(pantry_panel)
        console.print()
        
        # Diet
        hard_filters = diet.get('hard_filters', {})
        diet_panel = Panel(
            f"[bold]Alt text obrigatório:[/bold] {'✅ Sim' if hard_filters.get('must_have_alt_text') else '❌ Não'}\n"
            f"[bold]Mídia sensível bloqueada:[/bold] {'✅ Sim' if hard_filters.get('no_sensitive_media') else '❌ Não'}\n"
            f"[bold]Tamanho mínimo:[/bold] {hard_filters.get('min_content_length', 0)} caracteres\n"
            f"[bold]Palavras bloqueadas:[/bold] {len(diet.get('keyword_blocklist', []))}",
            title="🥗 Diet",
            border_style="red"
        )
        console.print(diet_panel)
        console.print()
        
        # Kitchen
        modifiers = kitchen.get('modifiers', [])
        mods_text = []
        for mod in modifiers:
            mod_type = mod.get('type', '')
            if mod_type == 'heat':
                mods_text.append(f"Heat: {mod.get('percentile_threshold')}%")
            elif mod_type == 'freshness':
                mods_text.append(f"Freshness: {mod.get('decay_minutes')} min")
            elif mod_type == 'connection':
                mods_text.append(f"Connection: +{mod.get('bonus_score')} pts")
        
        kitchen_panel = Panel(
            f"[bold]Ordenação:[/bold] {kitchen.get('base_sort', 'score')}\n"
            f"[bold]Modificadores:[/bold] {', '.join(mods_text) or 'Nenhum'}",
            title="🍳 Kitchen",
            border_style="yellow"
        )
        console.print(kitchen_panel)
        console.print()
        
        console.print("[dim]Pressione qualquer tecla para voltar...[/dim]")
        console.input()
    
    def show_comparison(self, recipe1: Dict[str, Any], recipe2: Dict[str, Any]):
        """Exibe comparação entre duas receitas"""
        console.clear()
        
        meta1 = recipe1.get('meta', {})
        meta2 = recipe2.get('meta', {})
        
        console.print(Panel.fit(
            f"[bold cyan]Comparação: {meta1.get('name')} vs {meta2.get('name')}[/bold cyan]",
            border_style="cyan"
        ))
        console.print()
        
        # Tabela de comparação
        table = Table(box=box.ROUNDED)
        table.add_column("Aspecto", style="cyan")
        table.add_column(meta1.get('name', 'Receita 1'), style="magenta")
        table.add_column(meta2.get('name', 'Receita 2'), style="green")
        
        pantry1 = recipe1.get('pantry', {})
        pantry2 = recipe2.get('pantry', {})
        diet1 = recipe1.get('diet', {})
        diet2 = recipe2.get('diet', {})
        kitchen1 = recipe1.get('kitchen', {})
        kitchen2 = recipe2.get('kitchen', {})
        
        table.add_row("Scope", pantry1.get('scope', 'unknown'), pantry2.get('scope', 'unknown'))
        table.add_row("Hashtags", str(len(pantry1.get('hashtags_include', []))), str(len(pantry2.get('hashtags_include', []))))
        table.add_row("Alt text obrigatório", 
                     '✅' if diet1.get('hard_filters', {}).get('must_have_alt_text') else '❌',
                     '✅' if diet2.get('hard_filters', {}).get('must_have_alt_text') else '❌')
        table.add_row("Ordenação", kitchen1.get('base_sort', 'score'), kitchen2.get('base_sort', 'score'))
        
        console.print(table)
        console.print()
        console.print("[dim]Pressione qualquer tecla para voltar...[/dim]")
        console.input()
    
    def filter_recipes(self, query: str):
        """Filtra receitas por nome"""
        query_lower = query.lower()
        self.filtered_recipes = [
            r for r in self.recipes
            if query_lower in r.get('meta', {}).get('name', '').lower()
        ]
        self.current_index = 0
    
    def get_current_recipe(self) -> Optional[Dict[str, Any]]:
        """Obtém receita atual"""
        if 0 <= self.current_index < len(self.filtered_recipes):
            return self.filtered_recipes[self.current_index]
        return None

