#!/usr/bin/env python3
"""
Entry point do dashboard CLI interativo
"""

import sys
import argparse
from pathlib import Path
from rich.console import Console
from rich.prompt import Prompt

# Imports locais
sys.path.insert(0, str(Path(__file__).parent))
from read_recipes import read_recipes, list_all_recipes, check_device
from dashboard_cli import RecipeDashboard
from dashboard_commands import DashboardCommands

# Imports opcionais
try:
    from evaluate_recipes import RecipeEvaluator
    from mastodon_api_client import MastodonAPIClient
    from config_loader import ConfigLoader
    EVALUATOR_AVAILABLE = True
except ImportError:
    EVALUATOR_AVAILABLE = False

console = Console()


def main():
    parser = argparse.ArgumentParser(description='Dashboard CLI para receitas do Feed Chef')
    parser.add_argument('account_id', nargs='?', help='Account ID para ler receitas do emulador')
    parser.add_argument('--recipe-file', help='Arquivo JSON com receita(s)')
    parser.add_argument('--use-api', action='store_true', help='Usa dados reais da API do Mastodon')
    parser.add_argument('--config', help='Arquivo de configuração')
    
    args = parser.parse_args()
    
    # Carrega receitas
    recipes = []
    
    if args.recipe_file:
        import json
        with open(args.recipe_file, 'r', encoding='utf-8') as f:
            data = json.load(f)
            if isinstance(data, list):
                recipes = data
            else:
                recipes = [data]
    elif args.account_id:
        if not check_device():
            console.print("[red]❌ Nenhum dispositivo conectado![/red]")
            sys.exit(1)
        recipes = read_recipes(args.account_id)
        if not recipes:
            console.print(f"[red]❌ Nenhuma receita encontrada para {args.account_id}[/red]")
            sys.exit(1)
    else:
        # Lista receitas disponíveis
        if check_device():
            account_ids = list_all_recipes()
            if not account_ids:
                console.print("[red]❌ Nenhuma receita encontrada no emulador![/red]")
                sys.exit(1)
            
            console.print("[cyan]📋 Contas com receitas:[/cyan]")
            for acc_id in account_ids:
                console.print(f"   - {acc_id}")
            console.print()
            console.print("[dim]Use: python3 dashboard.py <account_id>[/dim]")
            sys.exit(0)
        else:
            console.print("[red]❌ Nenhum dispositivo conectado e nenhum arquivo fornecido![/red]")
            parser.print_help()
            sys.exit(1)
    
    if not recipes:
        console.print("[red]❌ Nenhuma receita encontrada![/red]")
        sys.exit(1)
    
    # Configura avaliador se disponível
    evaluator = None
    if EVALUATOR_AVAILABLE and args.use_api:
        try:
            config_loader = ConfigLoader(args.config)
            mastodon_config = config_loader.get_mastodon_config()
            
            instance_url = mastodon_config.get('instance_url')
            access_token = mastodon_config.get('access_token')
            
            if instance_url:
                api_client = MastodonAPIClient(instance_url, access_token)
                evaluator = RecipeEvaluator(api_client=api_client, use_api=True)
        except Exception as e:
            console.print(f"[yellow]⚠️  Aviso: Não foi possível configurar API: {e}[/yellow]")
    
    if not evaluator and EVALUATOR_AVAILABLE:
        evaluator = RecipeEvaluator()
    
    # Inicializa dashboard
    dashboard = RecipeDashboard(recipes)
    commands = DashboardCommands(dashboard, evaluator)
    
    # Loop principal
    console.print("[green]✅ Dashboard iniciado![/green]")
    console.print("[dim]Digite 'help' para ver comandos disponíveis[/dim]\n")
    
    while True:
        try:
            user_input = Prompt.ask("[bold cyan]feedchef>[/bold cyan]").strip()
            
            if not user_input:
                continue
            
            parts = user_input.split()
            command = parts[0]
            cmd_args = parts[1:] if len(parts) > 1 else []
            
            should_continue = commands.execute(command, cmd_args)
            
            if not should_continue:
                break
                
        except KeyboardInterrupt:
            console.print("\n[yellow]Interrompido pelo usuário[/yellow]")
            if Prompt.ask("Deseja sair?", choices=["s", "n"], default="s") == "s":
                break
        except EOFError:
            break
        except Exception as e:
            console.print(f"[red]Erro: {e}[/red]")
    
    console.print("[cyan]👋 Até logo![/cyan]")


if __name__ == "__main__":
    main()

