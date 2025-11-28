import json
import os
import traceback
from collections import Counter
from datetime import datetime
from typing import Dict, List, Any, Optional
import math

class DecisionsAnalyzer:
    def __init__(self):
        self.session_data: Optional[Dict[str, Any]] = None
        self.all_sessions: List[Dict[str, Any]] = []
        self.recipe_cache: Dict[str, Dict[str, Any]] = {}

    def load_session(self, filepath: str) -> bool:
        """Carrega uma sessão individual de um arquivo JSON."""
        try:
            # Verificar se o arquivo existe e não está vazio
            if not os.path.exists(filepath):
                print(f"✗ Arquivo não encontrado: {filepath}")
                return False
            
            if os.path.getsize(filepath) == 0:
                print(f"✗ Arquivo vazio: {filepath}")
                return False
            
            with open(filepath, 'r', encoding='utf-8') as f:
                content = f.read().strip()
                if not content:
                    print(f"✗ Arquivo vazio: {filepath}")
                    return False
                
                self.session_data = json.loads(content)
                
                # Validar estrutura básica
                if not isinstance(self.session_data, dict) or 'session_id' not in self.session_data:
                    print(f"✗ Arquivo não contém uma sessão válida: {filepath}")
                    return False
                
            return True
        except FileNotFoundError:
            print(f"✗ Arquivo não encontrado: {filepath}")
            return False
        except PermissionError as e:
            print(f"✗ Erro de permissão ao ler {filepath}: {e}")
            return False
        except json.JSONDecodeError as e:
            # Mensagem mais amigável para arquivos vazios
            if str(e) == "Expecting value: line 1 column 1 (char 0)":
                print(f"✗ Arquivo vazio ou corrompido: {filepath}")
            else:
                print(f"✗ JSON inválido em {filepath}: {e}")
            return False
        except UnicodeDecodeError as e:
            print(f"✗ Erro de encoding ao ler {filepath}: {e}")
            return False
        except Exception as e:
            # Erro inesperado: logar com traceback completo para diagnóstico
            print(f"✗ Erro inesperado ao carregar sessão de {filepath}:")
            print(f"  Tipo: {type(e).__name__}")
            print(f"  Mensagem: {e}")
            traceback.print_exc()
            return False

    def load_all_sessions(self, directory: str, verbose: bool = True) -> int:
        """Carrega todas as sessões de um diretório."""
        self.all_sessions = []
        count = 0
        empty_files = 0
        invalid_json = 0
        other_errors = 0
        
        if not os.path.exists(directory):
            return 0
            
        for filename in os.listdir(directory):
            if filename.endswith('.json') and 'session' in filename:
                filepath = os.path.join(directory, filename)
                try:
                    # Verificar se o arquivo está vazio antes de tentar fazer parse
                    if os.path.getsize(filepath) == 0:
                        empty_files += 1
                        if verbose:
                            continue  # Ignorar silenciosamente arquivos vazios
                        continue
                    
                    with open(filepath, 'r', encoding='utf-8') as f:
                        content = f.read().strip()
                        if not content:
                            empty_files += 1
                            continue
                        
                        data = json.loads(content)
                        # Validar que o arquivo tem a estrutura esperada
                        if not isinstance(data, dict) or 'session_id' not in data:
                            invalid_json += 1
                            if verbose:
                                print(f"⚠ Arquivo sem estrutura de sessão: {filename}")
                            continue
                        
                        self.all_sessions.append(data)
                        count += 1
                        
                except FileNotFoundError:
                    # Arquivo pode ter sido removido durante o processamento
                    if verbose:
                        print(f"⚠ Arquivo não encontrado (pode ter sido removido): {filepath}")
                    continue
                except PermissionError as e:
                    other_errors += 1
                    if verbose:
                        print(f"✗ Erro de permissão ao ler {filepath}: {e}")
                    continue
                except json.JSONDecodeError as e:
                    invalid_json += 1
                    # Só mostrar erro detalhado se não for arquivo vazio
                    if verbose and str(e) != "Expecting value: line 1 column 1 (char 0)":
                        print(f"✗ JSON inválido em {filename}: {e}")
                    continue
                except UnicodeDecodeError as e:
                    other_errors += 1
                    if verbose:
                        print(f"✗ Erro de encoding ao ler {filepath}: {e}")
                    continue
                except Exception as e:
                    other_errors += 1
                    # Erro inesperado: logar com traceback completo para diagnóstico
                    if verbose:
                        print(f"✗ Erro inesperado ao processar {filepath}:")
                        print(f"  Tipo: {type(e).__name__}")
                        print(f"  Mensagem: {e}")
                        traceback.print_exc()
                    continue
        
        # Ordena por timestamp (mais recente primeiro)
        self.all_sessions.sort(key=lambda x: x.get('timestamp', ''), reverse=True)
        
        if self.all_sessions:
            # Priorizar sessões com dados válidos (fetched_count > 0)
            # Se a mais recente não tem dados, buscar a mais recente que tenha
            sessions_with_data = [
                s for s in self.all_sessions 
                if s.get('stages', {}).get('pantry', {}).get('fetched_count', 0) > 0
            ]
            
            if sessions_with_data:
                # Usar a sessão mais recente que tenha dados
                self.session_data = sessions_with_data[0]
            else:
                # Se nenhuma tem dados, usar a mais recente mesmo assim
                self.session_data = self.all_sessions[0]
        
        # Mostrar resumo se houver arquivos problemáticos
        if verbose and (empty_files > 0 or invalid_json > 0 or other_errors > 0):
            total_processed = count + empty_files + invalid_json + other_errors
            if empty_files > 0:
                print(f"⚠ {empty_files} arquivo(s) vazio(s) ignorado(s)")
            if invalid_json > 0:
                print(f"⚠ {invalid_json} arquivo(s) com JSON inválido ignorado(s)")
            if other_errors > 0:
                print(f"⚠ {other_errors} erro(s) ao processar arquivo(s)")
            if count > 0:
                print(f"✓ {count} sessão(ões) carregada(s) com sucesso")
            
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
        pantry_duration = pantry.get('duration_ms', 0)
        
        diet_input = diet.get('input_count', 0)
        diet_output = diet.get('output_count', 0)
        
        kitchen_input = kitchen.get('input_count', 0)
        kitchen_output = kitchen.get('output_count', 0)

        # Se não houver contagem explícita de kitchen output, inferir do número de decisões rankeadas
        if 'output_count' not in kitchen and kitchen.get('decisions'):
            kitchen_output = len([d for d in kitchen.get('decisions', []) if d.get('rank', -1) != -1])

        # Diagnóstico: verificar se não há dados e adicionar informações úteis
        has_no_data = fetched == 0 and deduplicated == 0 and diet_input == 0
        diagnosis = None
        if has_no_data:
            # Timeout: duração >= 30s E fetched_count == 0 (nenhum post foi retornado)
            # Isso indica que a operação foi interrompida por timeout antes de retornar dados
            if pantry_duration >= 30000 and fetched == 0:
                diagnosis = "timeout"
            elif pantry_duration > 0:
                # Operação completou mas não retornou resultados (pode ser filtros muito restritivos)
                diagnosis = "empty_result"
            else:
                # Operação não iniciou ou foi cancelada imediatamente
                diagnosis = "not_started"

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
            'total_conversion': (kitchen_output / fetched * 100) if fetched > 0 else 0,
            'diagnosis': diagnosis,
            'pantry_duration_ms': pantry_duration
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

    def list_sessions(self) -> List[Dict[str, str]]:
        """Lista todas as sessões carregadas com seus IDs e timestamps."""
        sessions = []
        for idx, session in enumerate(self.all_sessions):
            sessions.append({
                'index': idx,
                'session_id': session.get('session_id', 'unknown'),
                'recipe_id': session.get('recipe_id', 'unknown'),
                'timestamp': session.get('timestamp', 'unknown')
            })
        return sessions

    def select_session_by_id(self, session_id: str) -> bool:
        """Seleciona uma sessão pelo Session ID."""
        for session in self.all_sessions:
            if session.get('session_id') == session_id:
                self.session_data = session
                return True
        return False

    def load_recipe(self, recipe_id: str, recipe_dir: str = '.') -> Optional[Dict[str, Any]]:
        """Carrega uma receita pelo Recipe ID."""
        # Verificar cache primeiro
        if recipe_id in self.recipe_cache:
            return self.recipe_cache[recipe_id]
        
        # Tentar carregar do arquivo
        recipe_file = os.path.join(recipe_dir, f"recipe_{recipe_id}.json")
        if os.path.exists(recipe_file):
            try:
                with open(recipe_file, 'r', encoding='utf-8') as f:
                    recipe = json.load(f)
                    self.recipe_cache[recipe_id] = recipe
                    return recipe
            except Exception as e:
                print(f"✗ Erro ao carregar receita {recipe_id}: {e}")
                return None
        
        return None

    def format_recipe_human_readable(self, recipe: Optional[Dict[str, Any]], compact: bool = True) -> str:
        """Formata uma receita de forma legível para humanos."""
        if not recipe:
            return "Receita não encontrada"
        
        meta = recipe.get('meta', {})
        name = meta.get('name', 'Sem nome')
        icon = meta.get('icon', '📋')
        
        # Construir descrição legível
        if compact:
            # Versão compacta: apenas nome e principais características
            parts = [f"{icon} {name}"]
            
            pantry = recipe.get('pantry', {})
            scope = pantry.get('scope', 'unknown')
            scope_names = {
                'home': 'Home',
                'local': 'Local',
                'federated': 'Federada',
                'list': 'Lista'
            }
            scope_display = scope_names.get(scope, scope)
            parts.append(f"📡 {scope_display}")
            
            hashtags_include = pantry.get('hashtags_include', [])
            if hashtags_include:
                hashtags_str = ', '.join(hashtags_include[:2])
                if len(hashtags_include) > 2:
                    hashtags_str += f" +{len(hashtags_include) - 2}"
                parts.append(f"#{hashtags_str}")
            
            diet = recipe.get('diet', {})
            hard_filters = diet.get('hard_filters', {})
            filters_count = sum([
                1 if hard_filters.get('must_have_alt_text') else 0,
                1 if hard_filters.get('no_sensitive_media') else 0,
                1 if hard_filters.get('min_content_length', 0) > 0 else 0
            ])
            keyword_blocklist = diet.get('keyword_blocklist', [])
            if keyword_blocklist:
                filters_count += 1
            
            if filters_count > 0:
                parts.append(f"🔍 {filters_count} filtro(s)")
            
            kitchen = recipe.get('kitchen', {})
            base_sort = kitchen.get('base_sort', 'score')
            if base_sort == 'score':
                modifiers = kitchen.get('modifiers', [])
                if modifiers:
                    parts.append(f"⚙️ {len(modifiers)} mod.")
                else:
                    parts.append("⚙️ Score")
            else:
                parts.append("⚙️ Crono")
            
            return " • ".join(parts)
        else:
            # Versão completa: todas as informações
            parts = [f"{icon} {name}"]
            
            pantry = recipe.get('pantry', {})
            scope = pantry.get('scope', 'unknown')
            scope_names = {
                'home': 'Timeline Pessoal',
                'local': 'Timeline Local',
                'federated': 'Timeline Federada',
                'list': 'Lista'
            }
            scope_display = scope_names.get(scope, scope)
            
            hashtags_include = pantry.get('hashtags_include', [])
            hashtags_exclude = pantry.get('hashtags_exclude', [])
            
            if hashtags_include:
                parts.append(f"📌 Hashtags: {', '.join(hashtags_include)}")
            if hashtags_exclude:
                parts.append(f"🚫 Excluir: {', '.join(hashtags_exclude)}")
            
            diet = recipe.get('diet', {})
            hard_filters = diet.get('hard_filters', {})
            filters_active = []
            if hard_filters.get('must_have_alt_text'):
                filters_active.append("Alt Text obrigatório")
            if hard_filters.get('no_sensitive_media'):
                filters_active.append("Sem mídia sensível")
            if hard_filters.get('min_content_length', 0) > 0:
                filters_active.append(f"Mín. {hard_filters['min_content_length']} caracteres")
            
            keyword_blocklist = diet.get('keyword_blocklist', [])
            if keyword_blocklist:
                filters_active.append(f"Bloquear: {', '.join(keyword_blocklist[:3])}")
                if len(keyword_blocklist) > 3:
                    filters_active[-1] += f" (+{len(keyword_blocklist) - 3} mais)"
            
            if filters_active:
                parts.append(f"🔍 Filtros: {', '.join(filters_active)}")
            
            kitchen = recipe.get('kitchen', {})
            base_sort = kitchen.get('base_sort', 'score')
            sort_names = {
                'score': 'Por Score',
                'chronological': 'Cronológico'
            }
            parts.append(f"⚙️ Ordenação: {sort_names.get(base_sort, base_sort)}")
            
            modifiers = kitchen.get('modifiers', [])
            modifier_descriptions = []
            for mod in modifiers:
                mod_type = mod.get('type', 'unknown')
                if mod_type == 'freshness':
                    decay = mod.get('decay_minutes', 0)
                    hours = decay / 60
                    modifier_descriptions.append(f"Freshness ({hours:.0f}h)")
                elif mod_type == 'connection':
                    bonus = mod.get('bonus_score', 0)
                    modifier_descriptions.append(f"Conexão (+{bonus}pts)")
                elif mod_type == 'heat':
                    threshold = mod.get('percentile_threshold', 0)
                    modifier_descriptions.append(f"Heat (top {100 - threshold}%)")
            
            if modifier_descriptions:
                parts.append(f"🔥 Modificadores: {', '.join(modifier_descriptions)}")
            
            return " | ".join(parts)

    def list_available_recipes(self, recipe_dir: str = '.') -> List[Dict[str, str]]:
        """Lista todas as receitas disponíveis no diretório."""
        recipes = []
        if not os.path.exists(recipe_dir):
            return recipes
        
        for filename in os.listdir(recipe_dir):
            if filename.startswith('recipe_') and filename.endswith('.json'):
                recipe_id = filename.replace('recipe_', '').replace('.json', '')
                recipe = self.load_recipe(recipe_id, recipe_dir)
                if recipe:
                    meta = recipe.get('meta', {})
                    name = meta.get('name', 'Sem nome')
                    icon = meta.get('icon', '📋')
                    recipes.append({
                        'id': recipe_id,
                        'name': f"{icon} {name}",
                        'full_name': name,
                        'icon': icon
                    })
        
        return sorted(recipes, key=lambda x: x['full_name'].lower())

