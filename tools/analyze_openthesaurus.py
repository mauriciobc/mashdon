#!/usr/bin/env python3
"""
Script para analisar a estrutura do dump do OpenThesaurus
Identifica formato, idiomas disponíveis, estrutura de dados
"""

import re
import sys
from collections import defaultdict

def analyze_sql_dump(file_path):
    """Analisa o dump SQL do OpenThesaurus"""
    print(f"Analisando arquivo: {file_path}")
    print("=" * 60)
    
    languages = {}
    synset_count = 0
    term_count = 0
    term_by_lang = defaultdict(int)
    synset_visible = 0
    synset_invisible = 0
    
    # Estatísticas de termos
    term_lengths = []
    synset_sizes = defaultdict(int)
    
    # Exemplos
    sample_terms = []
    synset_terms = defaultdict(list)
    
    # Processar arquivo em chunks
    print("\nProcessando arquivo (pode demorar alguns minutos)...")
    
    with open(file_path, 'r', encoding='utf-8') as f:
        current_insert = None
        current_table = None
        
        for line_num, line in enumerate(f):
            # Detectar início de INSERT
            if 'INSERT INTO' in line.upper():
                # Finalizar INSERT anterior se houver
                if current_insert and current_table:
                    synset_ref = [synset_count]
                    term_ref = [term_count]
                    visible_ref = [synset_visible]
                    invisible_ref = [synset_invisible]
                    process_insert(current_table, current_insert, languages, 
                                 synset_ref, term_ref, term_by_lang,
                                 visible_ref, invisible_ref,
                                 term_lengths, synset_terms, sample_terms)
                    synset_count = synset_ref[0]
                    term_count = term_ref[0]
                    synset_visible = visible_ref[0]
                    synset_invisible = invisible_ref[0]
                
                # Novo INSERT
                table_match = re.search(r'INSERT INTO `(\w+)`', line, re.IGNORECASE)
                if table_match:
                    current_table = table_match.group(1)
                    current_insert = line
                else:
                    current_insert = None
                    current_table = None
            elif current_insert and current_table:
                # Continuar acumulando linhas do INSERT
                current_insert += line
                # Verificar se chegou ao fim do INSERT (ponto e vírgula)
                if ';' in line:
                    synset_ref = [synset_count]
                    term_ref = [term_count]
                    visible_ref = [synset_visible]
                    invisible_ref = [synset_invisible]
                    process_insert(current_table, current_insert, languages,
                                 synset_ref, term_ref, term_by_lang,
                                 visible_ref, invisible_ref,
                                 term_lengths, synset_terms, sample_terms)
                    synset_count = synset_ref[0]
                    term_count = term_ref[0]
                    synset_visible = visible_ref[0]
                    synset_invisible = invisible_ref[0]
                    current_insert = None
                    current_table = None
            
            # Progress indicator
            if line_num % 100000 == 0 and line_num > 0:
                print(f"  Processadas {line_num:,} linhas...")
    
    # Processar último INSERT se houver
    if current_insert and current_table:
        synset_ref = [synset_count]
        term_ref = [term_count]
        visible_ref = [synset_visible]
        invisible_ref = [synset_invisible]
        process_insert(current_table, current_insert, languages,
                     synset_ref, term_ref, term_by_lang,
                     visible_ref, invisible_ref,
                     term_lengths, synset_terms, sample_terms)
        synset_count = synset_ref[0]
        term_count = term_ref[0]
        synset_visible = visible_ref[0]
        synset_invisible = invisible_ref[0]
    
    # Calcular estatísticas finais
    for synset_id, terms in synset_terms.items():
        synset_sizes[len(terms)] += 1
    
    # Relatório
    print("\n" + "=" * 60)
    print("RELATÓRIO DE ANÁLISE")
    print("=" * 60)
    
    print("\n1. IDIOMAS DISPONÍVEIS:")
    if languages:
        for lang_id, lang_info in sorted(languages.items()):
            count = term_by_lang.get(lang_id, 0)
            print(f"  ID {lang_id}: {lang_info['code']} - {lang_info['name']} ({count:,} termos)")
    else:
        print("  Nenhum idioma encontrado")
    
    print(f"\n2. ANÁLISE DE SYNSETS:")
    print(f"  Total de synsets: {synset_count:,}")
    print(f"  Synsets visíveis: {synset_visible:,}")
    print(f"  Synsets invisíveis: {synset_invisible:,}")
    
    print(f"\n3. ANÁLISE DE TERMOS:")
    print(f"  Total de termos: {term_count:,}")
    if term_by_lang:
        print(f"  Termos por idioma:")
        for lang_id, count in sorted(term_by_lang.items()):
            lang_info = languages.get(lang_id, {'code': f'lang_{lang_id}', 'name': 'Unknown'})
            print(f"    {lang_info['code']} ({lang_info['name']}): {count:,} termos")
    
    if term_lengths:
        print(f"\n4. ESTATÍSTICAS DE COMPRIMENTO:")
        print(f"  Comprimento médio: {sum(term_lengths) / len(term_lengths):.1f} caracteres")
        print(f"  Comprimento mínimo: {min(term_lengths)}")
        print(f"  Comprimento máximo: {max(term_lengths)}")
    
    if synset_sizes:
        print(f"\n5. ANÁLISE DE SYNSETS (tamanho):")
        print(f"  Distribuição de tamanhos (amostra):")
        for size in sorted(synset_sizes.keys())[:10]:
            print(f"    {size} termos: {synset_sizes[size]:,} synsets")
    
    if sample_terms:
        print(f"\n6. EXEMPLOS DE TERMOS:")
        for i, term in enumerate(sample_terms[:5], 1):
            print(f"  {i}. '{term['word']}' (normalizado: '{term['normalized']}')")
            print(f"     Idioma: {term['lang']}, Synset: {term['synset']}")
    
    # Verificar se há português
    print(f"\n7. SUPORTE A PORTUGUÊS:")
    pt_langs = [lang for lang in languages.values() if 'portug' in lang['name'].lower() or lang['code'].startswith('pt')]
    if pt_langs:
        print(f"  ✓ Português encontrado:")
        for lang in pt_langs:
            lang_id = [k for k, v in languages.items() if v == lang][0]
            count = term_by_lang.get(lang_id, 0)
            print(f"    - {lang['code']} ({lang['name']}): {count:,} termos")
    else:
        print(f"  ✗ Português NÃO encontrado no dump")
        print(f"  Nota: OpenThesaurus contém apenas inglês e alemão.")
        print(f"  Recomendação: Usar dados em inglês e manter/expandir português manualmente.")
    
    # Salvar relatório
    report_path = file_path.replace('.sql', '_analysis_report.txt')
    with open(report_path, 'w', encoding='utf-8') as f:
        f.write("RELATÓRIO DE ANÁLISE - OpenThesaurus Dump\n")
        f.write("=" * 60 + "\n\n")
        f.write(f"Arquivo analisado: {file_path}\n\n")
        f.write(f"Idiomas: {len(languages)}\n")
        f.write(f"Synsets: {synset_count:,} (visíveis: {synset_visible:,})\n")
        f.write(f"Termos: {term_count:,}\n\n")
        f.write("Idiomas disponíveis:\n")
        for lang_id, lang_info in sorted(languages.items()):
            count = term_by_lang.get(lang_id, 0)
            f.write(f"  {lang_id}: {lang_info['code']} - {lang_info['name']} ({count:,} termos)\n")
    
    print(f"\n✓ Relatório salvo em: {report_path}")
    
    return {
        'languages': languages,
        'term_count': term_count,
        'synset_count': synset_count,
        'term_by_lang': term_by_lang
    }

def process_insert(table_name, insert_content, languages, synset_count_ref, term_count_ref, 
                  term_by_lang, synset_visible_ref, synset_invisible_ref,
                  term_lengths, synset_terms, sample_terms):
    """Processa um INSERT statement"""
    if table_name == 'language':
        # Formato: (id,version,'name','code',flag)
        values = re.findall(r"\((\d+),\d+,'([^']+)','([^']+)',[^\)]+\)", insert_content)
        for lang_id, name, code in values:
            languages[int(lang_id)] = {'code': code, 'name': name}
    
    elif table_name == 'synset':
        # Formato: (id,version,evaluation,is_visible,original_id,...)
        values = re.findall(r"\((\d+),\d+,[^,]*,(b?'[01]'|'[01]'|\d+),", insert_content)
        for synset_id, is_visible in values:
            synset_count_ref[0] += 1
            if "1" in str(is_visible):
                synset_visible_ref[0] += 1
            else:
                synset_invisible_ref[0] += 1
    
    elif table_name == 'term':
        # Formato: (id,version,lang_id,level_id,normalized_word,original_id,synset_id,user_comment,'word',normalized_word2)
        # Campos: id, version, language_id, level_id, normalized_word, original_id, synset_id, user_comment, word, normalized_word2
        # Pode ter NULLs, então precisamos ser cuidadosos
        # Regex: captura id, version, lang_id, level_id (pode ser NULL), normalized_word (pode ser NULL), original_id (pode ser NULL), synset_id, user_comment (pode ser NULL), word, normalized_word2 (pode ser NULL)
        values = re.findall(r"\((\d+),\d+,(\d+),([^,]*),([^,]*),([^,]*),(\d+),([^,]*),'([^']*)',([^\)]*)", insert_content)
        for term_id, lang_id, level_id, normalized_word, original_id, synset_id, user_comment, word, normalized_word2 in values:
            if word and word.strip():  # Ignorar termos vazios
                term_count_ref[0] += 1
                lang_id_int = int(lang_id)
                term_by_lang[lang_id_int] += 1
                normalized = normalized_word if normalized_word and normalized_word != 'NULL' else word
                synset_terms[int(synset_id)].append((word, normalized))
                
                term_lengths.append(len(word))
                
                if len(sample_terms) < 10:
                    lang_code = languages.get(lang_id_int, {}).get('code', 'unknown')
                    sample_terms.append({
                        'id': term_id,
                        'word': word,
                        'normalized': normalized,
                        'lang': lang_code,
                        'synset': synset_id
                    })

if __name__ == '__main__':
    if len(sys.argv) < 2:
        print("Uso: python analyze_openthesaurus.py <caminho_para_dump.sql>")
        sys.exit(1)
    
    analyze_sql_dump(sys.argv[1])
