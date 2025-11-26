#!/usr/bin/env python3
import os
import sys
import argparse
import webbrowser
from rich.console import Console
from rich.table import Table
from rich.panel import Panel
from rich.prompt import Prompt
from rich.layout import Layout
from rich import box
from rich.tree import Tree
from rich.bar import Bar

from decisions_analyzer import DecisionsAnalyzer
try:
    import fetch_logs
    FETCH_AVAILABLE = True
except ImportError:
    FETCH_AVAILABLE = False

console = Console()
analyzer = DecisionsAnalyzer()

def format_number(num):
    if isinstance(num, float):
        return f"{num:.2f}"
    return str(num)

def show_header():
    if not analyzer.session_data:
        return
        
    meta = analyzer.session_data
    grid = Table.grid(expand=True)
    grid.add_column(justify="left")
    grid.add_column(justify="right")
    
    grid.add_row(
        f"[bold cyan]Session ID:[/bold cyan] {meta.get('session_id')}",
        f"[bold yellow]Time:[/bold yellow] {meta.get('timestamp')}"
    )
    grid.add_row(
        f"[bold green]Recipe ID:[/bold green] {meta.get('recipe_id')}",
        ""
    )
    
    console.print(Panel(grid, title="📊 Feed Chef Decision Analysis", border_style="blue"))

def show_funnel():
    stats = analyzer.get_funnel_stats()
    if not stats:
        console.print("[red]No data available[/red]")
        return

    # Visual Funnel
    console.print("\n[bold]Conversion Funnel[/bold]")
    
    max_val = stats['fetched']
    if max_val == 0: max_val = 1
    
    def get_bar(val, color):
        width = int((val / max_val) * 50)
        return f"[{color}]{'█' * width}[/{color}] ({val})"

    table = Table(box=box.SIMPLE)
    table.add_column("Stage")
    table.add_column("Count", justify="right")
    table.add_column("Visualization")
    table.add_column("Conversion", justify="right")

    table.add_row("Pantry (Fetched)", str(stats['fetched']), get_bar(stats['fetched'], "blue"), "100%")
    table.add_row("Pantry (Deduped)", str(stats['deduplicated']), get_bar(stats['deduplicated'], "cyan"), "-")
    table.add_row("Diet (Input)", str(stats['diet_input']), get_bar(stats['diet_input'], "yellow"), "-")
    table.add_row("Diet (Output)", str(stats['diet_output']), get_bar(stats['diet_output'], "green"), f"{stats['conversion_pantry_diet']:.1f}%")
    table.add_row("Kitchen (Final)", str(stats['kitchen_output']), get_bar(stats['kitchen_output'], "magenta"), f"{stats['total_conversion']:.1f}%")

    console.print(table)

def show_diet_analysis():
    stats = analyzer.get_diet_breakdown()
    if not stats:
        console.print("[red]No diet data available[/red]")
        return

    console.print(f"\n[bold]Diet Analysis[/bold] (Pass Rate: {stats['pass_rate']:.1f}%)")
    
    # Reasons Table
    r_table = Table(title="Filter Reasons", box=box.ROUNDED)
    r_table.add_column("Reason", style="red")
    r_table.add_column("Count", justify="right")
    r_table.add_column("% of Rejections", justify="right")
    
    total_filtered = stats['filtered_count']
    if total_filtered > 0:
        for reason, count in stats['reasons_breakdown'].items():
            pct = (count / total_filtered) * 100
            r_table.add_row(reason, str(count), f"{pct:.1f}%")
    else:
        r_table.add_row("No rejections", "0", "-")
        
    console.print(r_table)

    # Blocked Keywords
    if stats['top_blocked_keywords']:
        k_table = Table(title="Top Blocked Keywords", box=box.SIMPLE)
        k_table.add_column("Keyword", style="yellow")
        k_table.add_column("Count", justify="right")
        
        for kw, count in stats['top_blocked_keywords'].items():
            k_table.add_row(kw, str(count))
        
        console.print(k_table)

def show_kitchen_scores():
    stats = analyzer.get_score_distribution()
    if not stats:
        console.print("[red]No score data available[/red]")
        return

    console.print("\n[bold]Kitchen Score Distribution[/bold]")
    
    # Stats Grid
    grid = Table.grid(expand=True, padding=(0, 2))
    grid.add_column("Metric", justify="right", style="cyan")
    grid.add_column("Value", justify="left", style="bold")
    grid.add_column("Metric", justify="right", style="cyan")
    grid.add_column("Value", justify="left", style="bold")
    
    grid.add_row("Min:", f"{stats['min']:.2f}", "Max:", f"{stats['max']:.2f}")
    grid.add_row("Avg:", f"{stats['avg']:.2f}", "Median (P50):", f"{stats['p50']:.2f}")
    grid.add_row("P90:", f"{stats['p90']:.2f}", "Eliminated:", str(stats['eliminated_count']))
    
    console.print(Panel(grid))

    # Top Posts
    t_table = Table(title="Top 10 Ranked Posts", box=box.ROUNDED)
    t_table.add_column("#", style="green")
    t_table.add_column("ID", style="dim")
    t_table.add_column("Score", style="bold magenta")
    t_table.add_column("Base", style="blue")
    t_table.add_column("Freshness", style="cyan")
    t_table.add_column("Sentiment", style="yellow")
    t_table.add_column("Trend", style="red")
    
    for post in stats['top_10']:
        bd = post['breakdown']
        t_table.add_row(
            str(post['rank']),
            post['id'][:8] + "...",
            f"{post['score']:.2f}",
            f"{bd.get('base', 0):.2f}",
            f"{bd.get('freshness_factor', 1.0):.2f}",
            f"{bd.get('sentiment_boost', 1.0):.2f}",
            f"{bd.get('trend_boost', 1.0):.2f}"
        )
        
    console.print(t_table)

def show_authors():
    stats = analyzer.get_author_stats()
    if not stats:
        console.print("[red]No author data available[/red]")
        return

    console.print(f"\n[bold]Demographics[/bold] (Unique Authors: {stats['unique_authors']}, Instances: {stats['unique_instances']})")
    
    # Top Instances
    i_table = Table(title="Top Instances", box=box.SIMPLE)
    i_table.add_column("Instance", style="blue")
    i_table.add_column("Count", justify="right")
    i_table.add_column("Pass Rate", justify="right")
    
    instance_stats = stats['instance_stats']
    
    for instance, count in stats['top_instances'].items():
        istat = instance_stats.get(instance, {})
        total = istat.get('total', 0)
        passed = istat.get('passed', 0)
        rate = (passed / total * 100) if total > 0 else 0
        
        color = "green" if rate > 80 else "yellow" if rate > 50 else "red"
        
        i_table.add_row(instance, str(count), f"[{color}]{rate:.1f}%[/{color}]")
        
    console.print(i_table)

def export_html(filepath):
    """Gera relatório HTML usando Jinja2 (simulado aqui com replace simples para não adicionar deps complexas se não tiver)"""
    try:
        from jinja2 import Environment, FileSystemLoader
        env = Environment(loader=FileSystemLoader('templates'))
        template = env.get_template('decisions_report.html')
        
        # Preparar dados para o template
        funnel = analyzer.get_funnel_stats()
        diet = analyzer.get_diet_breakdown()
        scores = analyzer.get_score_distribution()
        perf = analyzer.get_performance_stats()
        
        # Dados para gráficos
        diet_labels = list(diet['reasons_breakdown'].keys())
        diet_values = list(diet['reasons_breakdown'].values())
        
        html_content = template.render(
            session_id=analyzer.session_data.get('session_id'),
            recipe_id=analyzer.session_data.get('recipe_id'),
            timestamp=analyzer.session_data.get('timestamp'),
            
            # Funnel
            fetched_count=funnel.get('fetched', 0),
            diet_input=funnel.get('diet_input', 0),
            diet_output=funnel.get('diet_output', 0),
            kitchen_output=funnel.get('kitchen_output', 0),
            
            # Diet
            pass_rate=diet.get('pass_rate', 0),
            diet_rejection_labels=diet_labels,
            diet_rejection_values=diet_values,
            
            # Kitchen
            score_stats=scores,
            top_posts=scores.get('top_10', []),
            
            # Performance
            duration_ms=perf.get('pantry_duration_ms', 0),
            throughput=perf.get('throughput_posts_sec', 0)
        )
        
        with open(filepath, 'w', encoding='utf-8') as f:
            f.write(html_content)
            
        console.print(f"[green]Relatório exportado para {filepath}[/green]")
        
        try:
            if sys.stdin.isatty() and Prompt.ask("Abrir no navegador?", choices=["s", "n"], default="s") == "s":
                webbrowser.open('file://' + os.path.abspath(filepath))
        except Exception:
            pass # Ignorar erro de input em modo não-interativo
            
    except ImportError:
        console.print("[red]Erro: jinja2 não instalado. Instale com 'pip install jinja2'[/red]")
    except Exception as e:
        console.print(f"[red]Erro ao exportar HTML: {e}[/red]")

def do_fetch_logs():
    """Executa o download de logs"""
    if not FETCH_AVAILABLE:
        console.print("[red]Módulo fetch_logs não disponível[/red]")
        return False
        
    return fetch_logs.fetch_logs()

def main():
    parser = argparse.ArgumentParser(description='Feed Chef Decisions Dashboard')
    parser.add_argument('file', nargs='?', help='Arquivo JSON de log de decisão')
    parser.add_argument('--dir', help='Diretório de logs para carregar histórico', default='feed_chef_logs')
    parser.add_argument('--export', help='Exportar relatório HTML para o arquivo especificado')
    parser.add_argument('--fetch', action='store_true', help='Baixar logs do dispositivo conectado antes de iniciar')
    
    args = parser.parse_args()
    
    # Fetch inicial se solicitado
    if args.fetch:
        do_fetch_logs()
    
    loaded = False
    
    if args.file:
        if analyzer.load_session(args.file):
            loaded = True
            console.print(f"[green]Sessão carregada: {args.file}[/green]")
    elif os.path.exists(args.dir):
        count = analyzer.load_all_sessions(args.dir)
        if count > 0:
            loaded = True
            console.print(f"[green]{count} sessões carregadas de {args.dir}[/green]")
            
    if not loaded:
        # Tentar carregar o último arquivo gerado localmente se existir
        latest = "recipe_decisions_latest.json"
        if os.path.exists(latest):
            if analyzer.load_session(latest):
                loaded = True
                console.print(f"[yellow]Usando arquivo padrão: {latest}[/yellow]")
        
    if not loaded and not args.fetch:
        console.print("[red]Nenhum arquivo de log encontrado![/red]")
        console.print("Use: python3 decisions_dashboard.py <arquivo.json> ou --dir <diretorio> ou --fetch")
        if not FETCH_AVAILABLE:
             return
        
        if Prompt.ask("\nDeseja tentar baixar logs do dispositivo agora?", choices=["s", "n"], default="s") == "s":
            if do_fetch_logs():
                # Tentar carregar novamente do diretório padrão
                count = analyzer.load_all_sessions('feed_chef_logs')
                if count > 0:
                    loaded = True
                    console.print(f"[green]{count} sessões carregadas![/green]")
        
        if not loaded:
            return

    if args.export:
        export_html(args.export)
        return

    # Modo Interativo
    while True:
        show_header()
        console.print("\n[bold cyan]Comandos:[/bold cyan]")
        console.print("  1. Funnel Analysis (f)")
        console.print("  2. Diet Breakdown (d)")
        console.print("  3. Kitchen Scores (k)")
        console.print("  4. Author Stats (a)")
        console.print("  5. Export HTML (e)")
        if FETCH_AVAILABLE:
            console.print("  6. Fetch Logs from Device (L)")
        console.print("  0. Sair (q)")
        
        options = ["1", "2", "3", "4", "5", "0", "f", "d", "k", "a", "e", "q"]
        if FETCH_AVAILABLE:
            options.extend(["6", "l"])
            
        choice = Prompt.ask("\nEscolha uma opção", choices=options, default="1")
        
        console.clear()
        
        if choice in ["0", "q"]:
            break
        elif choice in ["1", "f"]:
            show_funnel()
        elif choice in ["2", "d"]:
            show_diet_analysis()
        elif choice in ["3", "k"]:
            show_kitchen_scores()
        elif choice in ["4", "a"]:
            show_authors()
        elif choice in ["5", "e"]:
            filename = Prompt.ask("Nome do arquivo", default="report.html")
            export_html(filename)
        elif choice in ["6", "l"] and FETCH_AVAILABLE:
            if do_fetch_logs():
                # Recarregar sessões
                count = analyzer.load_all_sessions('feed_chef_logs')
                console.print(f"[green]Dashboard atualizado! {count} sessões disponíveis.[/green]")
            
        if choice not in ["5", "e"]:
            Prompt.ask("\n[dim]Pressione Enter para voltar...[/dim]")
            console.clear()

if __name__ == "__main__":
    main()
