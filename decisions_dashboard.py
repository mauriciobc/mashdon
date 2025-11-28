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
    recipe_id = meta.get('recipe_id', 'unknown')
    
    # Carregar e formatar receita
    recipe = analyzer.load_recipe(recipe_id)
    recipe_display = analyzer.format_recipe_human_readable(recipe)
    
    # Truncar receita se muito longa
    max_width = 80
    if len(recipe_display) > max_width:
        recipe_display = recipe_display[:max_width-3] + "..."
    
    grid = Table.grid(expand=True)
    grid.add_column(justify="left")
    grid.add_column(justify="right")
    
    session_id = meta.get('session_id', 'unknown')
    session_id_short = session_id[:8] + "..." if len(session_id) > 8 else session_id
    
    grid.add_row(
        f"[bold cyan]Session ID:[/bold cyan] {session_id_short}",
        f"[bold yellow]Time:[/bold yellow] {meta.get('timestamp', 'unknown')}"
    )
    grid.add_row(
        f"[bold green]Recipe:[/bold green] {recipe_display}",
        ""
    )
    
    console.print(Panel(grid, title="📊 Feed Chef Decision Analysis", border_style="blue"))

def show_funnel():
    stats = analyzer.get_funnel_stats()
    if not stats:
        console.print("[red]No data available[/red]")
        return

    # Verificar se não há dados e mostrar diagnóstico
    diagnosis = stats.get('diagnosis')
    if stats['fetched'] == 0:
        # Mostrar diagnóstico apenas uma vez, de forma clara e concisa
        if diagnosis == "timeout":
            duration_sec = stats.get('pantry_duration_ms', 0) / 1000
            console.print("\n[bold red]⏱️  Timeout Detectado[/bold red]")
            console.print(f"[yellow]A busca expirou após {duration_sec:.1f}s sem retornar posts.[/yellow]")
            console.print("[dim]Possíveis causas: problemas de conectividade, servidor lento ou filtros muito restritivos.[/dim]")
        elif diagnosis == "empty_result":
            console.print("\n[bold yellow]⚠️  Sessão sem dados[/bold yellow]")
            console.print("[yellow]A busca completou mas não retornou nenhum post.[/yellow]")
            console.print("[dim]Verifique os filtros da receita (scope, hashtags, etc.)[/dim]")
        elif diagnosis == "not_started":
            console.print("\n[bold yellow]⚠️  Sessão não iniciada[/bold yellow]")
            console.print("[yellow]A sessão não iniciou o processo de busca.[/yellow]")
        else:
            console.print("\n[bold yellow]⚠️  Sessão sem dados[/bold yellow]")
        
        console.print("[dim]💡 Dica: Use 's' para selecionar uma sessão diferente ou 'r' para escolher outra receita[/dim]")
        
        # Mostrar informações sobre sessões disponíveis
        if analyzer.all_sessions:
            sessions_with_data = [
                s for s in analyzer.all_sessions 
                if s.get('stages', {}).get('pantry', {}).get('fetched_count', 0) > 0
            ]
            if sessions_with_data:
                console.print(f"\n[green]✓ {len(sessions_with_data)} sessão(ões) com dados disponível(is)[/green]")
    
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
        from jinja2 import Environment, FileSystemLoader, select_autoescape
        env = Environment(
            loader=FileSystemLoader('templates'),
            autoescape=select_autoescape(['html', 'xml'])
        )
        template = env.get_template('decisions_report.html')
        
        # Preparar dados para o template
        funnel = analyzer.get_funnel_stats()
        diet = analyzer.get_diet_breakdown()
        scores = analyzer.get_score_distribution()
        perf = analyzer.get_performance_stats()
        
        if not all([funnel, diet, scores]):
            console.print("[red]Insufficient data to generate report[/red]")
            return
        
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

def select_session():
    """Permite selecionar uma sessão pelo Session ID."""
    sessions = analyzer.list_sessions()
    if not sessions:
        console.print("[red]Nenhuma sessão carregada[/red]")
        return False
    
    # Criar tabela de sessões
    s_table = Table(title="Sessões Disponíveis", box=box.ROUNDED)
    s_table.add_column("#", style="cyan", justify="right")
    s_table.add_column("Session ID", style="blue")
    s_table.add_column("Recipe ID", style="green")
    s_table.add_column("Timestamp", style="yellow")
    
    for idx, session in enumerate(sessions):
        session_id_short = session['session_id'][:8] + "..." if len(session['session_id']) > 8 else session['session_id']
        recipe_id_short = session['recipe_id'][:8] + "..." if len(session['recipe_id']) > 8 else session['recipe_id']
        s_table.add_row(
            str(idx + 1),
            session_id_short,
            recipe_id_short,
            session['timestamp']
        )
    
    console.print(s_table)
    
    try:
        choice = Prompt.ask("\nEscolha o número da sessão (ou 'c' para cancelar)", default="c")
        if choice.lower() == 'c':
            return False
        
        idx = int(choice) - 1
        if 0 <= idx < len(sessions):
            selected = sessions[idx]
            if analyzer.select_session_by_id(selected['session_id']):
                console.print(f"[green]Sessão selecionada: {selected['session_id'][:8]}...[/green]")
                return True
            else:
                console.print("[red]Erro ao selecionar sessão[/red]")
                return False
        else:
            console.print("[red]Número inválido[/red]")
            return False
    except (ValueError, KeyboardInterrupt):
        return False

def select_recipe():
    """Permite selecionar uma receita e filtrar sessões por ela."""
    recipes = analyzer.list_available_recipes()
    if not recipes:
        console.print("[red]Nenhuma receita encontrada no diretório atual[/red]")
        return False
    
    # Criar tabela de receitas
    r_table = Table(title="Receitas Disponíveis", box=box.ROUNDED)
    r_table.add_column("#", style="cyan", justify="right")
    r_table.add_column("Nome", style="bold green")
    r_table.add_column("ID", style="dim")
    
    for idx, recipe in enumerate(recipes):
        recipe_id_short = recipe['id'][:8] + "..." if len(recipe['id']) > 8 else recipe['id']
        r_table.add_row(
            str(idx + 1),
            recipe['name'],
            recipe_id_short
        )
    
    console.print(r_table)
    
    try:
        choice = Prompt.ask("\nEscolha o número da receita (ou 'c' para cancelar)", default="c")
        if choice.lower() == 'c':
            return False
        
        idx = int(choice) - 1
        if 0 <= idx < len(recipes):
            selected_recipe_id = recipes[idx]['id']
            
            # Filtrar sessões por receita
            matching_sessions = [s for s in analyzer.all_sessions if s.get('recipe_id') == selected_recipe_id]
            
            if not matching_sessions:
                console.print(f"[yellow]Nenhuma sessão encontrada para a receita {recipes[idx]['name']}[/yellow]")
                return False
            
            # Se houver apenas uma, selecionar automaticamente
            if len(matching_sessions) == 1:
                analyzer.session_data = matching_sessions[0]
                console.print(f"[green]Sessão selecionada automaticamente para {recipes[idx]['name']}[/green]")
                return True
            
            # Se houver múltiplas, mostrar para escolher
            console.print(f"\n[bold]Encontradas {len(matching_sessions)} sessões para esta receita:[/bold]")
            s_table = Table(box=box.SIMPLE)
            s_table.add_column("#", style="cyan", justify="right")
            s_table.add_column("Session ID", style="blue")
            s_table.add_column("Timestamp", style="yellow")
            
            for idx2, session in enumerate(matching_sessions):
                session_id_short = session['session_id'][:8] + "..." if len(session['session_id']) > 8 else session['session_id']
                s_table.add_row(
                    str(idx2 + 1),
                    session_id_short,
                    session.get('timestamp', 'unknown')
                )
            
            console.print(s_table)
            
            choice2 = Prompt.ask("Escolha o número da sessão (ou 'c' para cancelar)", default="c")
            if choice2.lower() == 'c':
                return False
            
            idx2 = int(choice2) - 1
            if 0 <= idx2 < len(matching_sessions):
                analyzer.session_data = matching_sessions[idx2]
                console.print(f"[green]Sessão selecionada![/green]")
                return True
            else:
                console.print("[red]Número inválido[/red]")
                return False
        else:
            console.print("[red]Número inválido[/red]")
            return False
    except (ValueError, KeyboardInterrupt):
        return False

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
        
        if not loaded:
            if not FETCH_AVAILABLE:
                console.print("[red]Nenhum arquivo de log encontrado![/red]")
                console.print("Use: python3 decisions_dashboard.py <arquivo.json> ou --dir <diretorio>")
                return
            
            console.print("[red]Nenhum arquivo de log encontrado![/red]")
            console.print("Use: python3 decisions_dashboard.py <arquivo.json> ou --dir <diretorio> ou --fetch")
            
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
        console.print("  s. Selecionar Sessão (s)")
        console.print("  r. Selecionar Receita (r)")
        if FETCH_AVAILABLE:
            console.print("  L. Fetch Logs from Device (L)")
        console.print("  0. Sair (q)")
        
        options = ["1", "2", "3", "4", "5", "0", "f", "d", "k", "a", "e", "q", "s", "r"]
        if FETCH_AVAILABLE:
            options.extend(["6", "l", "L"])
            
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
        elif choice in ["s"]:
            if select_session():
                console.print("[green]Sessão alterada com sucesso![/green]")
        elif choice in ["r"]:
            if select_recipe():
                console.print("[green]Receita selecionada![/green]")
        elif choice in ["6", "l", "L"] and FETCH_AVAILABLE:
            if do_fetch_logs():
                # Recarregar sessões
                count = analyzer.load_all_sessions('feed_chef_logs')
                console.print(f"[green]Dashboard atualizado! {count} sessões disponíveis.[/green]")
            
        if choice not in ["5", "e", "s", "r"]:
            Prompt.ask("\n[dim]Pressione Enter para voltar...[/dim]")
            console.clear()

if __name__ == "__main__":
    main()
