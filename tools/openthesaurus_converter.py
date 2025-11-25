#!/usr/bin/env python3
"""
Script para converter dump SQL do OpenThesaurus para formato JSON de sinônimos
"""

import re
import json
import sys
import argparse
from collections import defaultdict
from unicodedata import normalize

def normalize_text(text, remove_accents=False):
    """Normaliza texto: lowercase, remove acentos opcionalmente"""
    if not text:
        return ""
    
    # Normalizar Unicode (NFD -> NFC)
    text = normalize('NFC', text)
    
    # Converter para lowercase
    text = text.lower().strip()
    
    # Remover acentos se solicitado
    if remove_accents:
        # Decompor e remover diacríticos
        text = normalize('NFD', text)
        text = ''.join(c for c in text if not normalize('NKD', c).startswith('M'))
        text = normalize('NFC', text)
    
    return text

def is_valid_term(term, min_length=2, max_length=50):
    """Valida se um termo deve ser incluído"""
    if not term:
        return False
    
    # Verificar comprimento
    if len(term) < min_length or len(term) > max_length:
        return False
    
    # Verificar se contém apenas letras, números e espaços
    if not re.match(r'^[a-záàâãéêíóôõúçñ\s]+$', term, re.IGNORECASE):
        return False
    
    return True

def limit_synonyms(synonyms, max_count=20):
    """Limita número de sinônimos"""
    return synonyms[:max_count]

def get_available_languages(file_path):
    """Extrai lista de idiomas disponíveis do dump SQL"""
    languages = {}
    with open(file_path, 'r', encoding='utf-8') as f:
        for line in f:
            if 'INSERT INTO `language`' in line:
                values = re.findall(r"\((\d+),\d+,'([^']+)','([^']+)',[^\)]+\)", line)
                for lang_id, name, code in values:
                    languages[int(lang_id)] = {'code': code, 'name': name}
                break
    return languages

def parse_sql_dump(file_path, target_languages=None, max_synonyms=20, remove_accents=False):
    """
    Parse do dump SQL do OpenThesaurus
    
    Args:
        file_path: Caminho para o arquivo SQL
        target_languages: Lista de códigos de idioma a processar (ex: ['en', 'de'])
                          Se None, processa todos os idiomas disponíveis
        max_synonyms: Número máximo de sinônimos por termo
        remove_accents: Se deve remover acentos
    
    Returns:
        Se target_languages contém apenas um idioma: dict monolíngue {term: [synonyms]}
        Se target_languages contém múltiplos idiomas: dict multilíngue {lang: {term: [synonyms]}}
    """
    if target_languages is None:
        target_languages = []
    
    # Se lista vazia ou None, detectar todos os idiomas disponíveis
    if not target_languages:
        available_langs = get_available_languages(file_path)
        target_languages = [lang['code'] for lang in available_langs.values()]
        print(f"Detectando idiomas automaticamente: {target_languages}")
    
    is_multilingual = len(target_languages) > 1
    
    print(f"Processando dump SQL: {file_path}")
    print(f"Idiomas alvo: {', '.join(target_languages)}")
    print(f"Modo: {'Multilíngue' if is_multilingual else 'Monolíngue'}")
    print(f"Máximo de sinônimos por termo: {max_synonyms}")
    print("=" * 60)
    
    languages = get_available_languages(file_path)
    
    # Mapear códigos de idioma para IDs
    lang_id_map = {}
    for lang_id, lang_info in languages.items():
        if lang_info['code'] in target_languages:
            lang_id_map[lang_info['code']] = lang_id
            print(f"  Idioma '{lang_info['code']}' ({lang_info['name']}) encontrado (ID: {lang_id})")
    
    if not lang_id_map:
        print(f"Erro: Nenhum dos idiomas {target_languages} encontrado!")
        print(f"Idiomas disponíveis: {[l['code'] for l in languages.values()]}")
        return None
    
    # Carregar termos para todos os idiomas
    print("\n2. Carregando termos...")
    synset_terms_by_lang = defaultdict(lambda: defaultdict(list))  # lang_code -> synset_id -> [(word, normalized), ...]
    term_count_by_lang = defaultdict(int)
    processed_lines = 0
    
    with open(file_path, 'r', encoding='utf-8') as f:
        for line in f:
            if 'INSERT INTO `term`' in line:
                # Formato: (id,version,lang_id,level_id,normalized_word,original_id,synset_id,user_comment,'word',normalized_word2)
                values = re.findall(r"\((\d+),\d+,(\d+),([^,]*),([^,]*),([^,]*),(\d+),([^,]*),'([^']*)',([^\)]*)", line)
                
                for term_id, lang_id, level_id, normalized_word, original_id, synset_id, user_comment, word, normalized_word2 in values:
                    lang_id_int = int(lang_id)
                    
                    # Encontrar código do idioma
                    lang_code = None
                    for code, lid in lang_id_map.items():
                        if lid == lang_id_int:
                            lang_code = code
                            break
                    
                    if lang_code is None:
                        continue  # Pular idiomas não solicitados
                    
                    if word and word.strip():
                        term_count_by_lang[lang_code] += 1
                        normalized = normalized_word if normalized_word and normalized_word != 'NULL' else word
                        synset_terms_by_lang[lang_code][int(synset_id)].append((word, normalized))
                
                processed_lines += 1
                if processed_lines % 10 == 0:
                    total_terms = sum(term_count_by_lang.values())
                    print(f"  Processadas {processed_lines} linhas, {total_terms:,} termos encontrados...")
    
    for lang_code, count in term_count_by_lang.items():
        print(f"  Total de termos em '{lang_code}': {count:,}")
        print(f"  Total de synsets em '{lang_code}': {len(synset_terms_by_lang[lang_code]):,}")
    
    # Construir dicionários de sinônimos por idioma
    print("\n3. Construindo dicionários de sinônimos...")
    result_by_lang = {}
    
    for lang_code in target_languages:
        if lang_code not in synset_terms_by_lang:
            print(f"  Aviso: Nenhum termo encontrado para '{lang_code}'")
            result_by_lang[lang_code] = {}
            continue
        
        synonyms_dict = defaultdict(set)
        synset_terms = synset_terms_by_lang[lang_code]
        
        for synset_id, terms in synset_terms.items():
            if len(terms) < 2:
                continue  # Pular synsets com menos de 2 termos
            
            # Normalizar todos os termos
            normalized_terms = []
            for word, normalized in terms:
                norm_word = normalize_text(word, remove_accents)
                if is_valid_term(norm_word):
                    normalized_terms.append(norm_word)
            
            # Criar relações bidirecionais
            for i, term1 in enumerate(normalized_terms):
                for term2 in normalized_terms[i+1:]:
                    if term1 != term2:
                        synonyms_dict[term1].add(term2)
                        synonyms_dict[term2].add(term1)
        
        # Converter para formato JSON
        result = {}
        for term, synonyms in synonyms_dict.items():
            synonyms_list = sorted(list(synonyms))
            synonyms_list = limit_synonyms(synonyms_list, max_synonyms)
            if synonyms_list:
                result[term] = synonyms_list
        
        result_by_lang[lang_code] = result
        print(f"  '{lang_code}': {len(result):,} termos únicos")
    
    # Retornar formato apropriado
    if is_multilingual:
        return result_by_lang
    else:
        # Modo monolíngue: retornar dict simples
        return result_by_lang.get(target_languages[0], {})

def is_multilingual_format(data):
    """Verifica se o JSON está no formato multilíngue"""
    if not isinstance(data, dict):
        return False
    # Formato multilíngue tem chaves de idioma no topo (não começam com _)
    # e não tem termos diretos no nível raiz (exceto metadados)
    has_lang_keys = any(k in data for k in ['pt', 'en', 'de', 'es', 'fr', 'nl', 'pl', 'sk', 'sl', 'el', 'no'])
    has_metadata = any(k.startswith('_') for k in data.keys())
    has_direct_terms = any(not k.startswith('_') and isinstance(v, list) for k, v in data.items())
    
    # Se tem chaves de idioma e metadados, é multilíngue
    if has_lang_keys and has_metadata:
        return True
    # Se tem chaves de idioma mas não tem termos diretos, é multilíngue
    if has_lang_keys and not has_direct_terms:
        return True
    return False

def merge_with_existing(existing_file, new_data, new_languages=None):
    """
    Mescla novos dados com arquivo existente
    
    Args:
        existing_file: Caminho para arquivo JSON existente
        new_data: Novos dados (pode ser monolíngue ou multilíngue)
        new_languages: Lista de idiomas nos novos dados (se multilíngue)
    
    Returns:
        Dados mesclados no formato apropriado
    """
    try:
        with open(existing_file, 'r', encoding='utf-8') as f:
            existing = json.load(f)
    except FileNotFoundError:
        existing = {}
    except json.JSONDecodeError:
        print(f"  Aviso: Erro ao ler arquivo existente, começando do zero")
        existing = {}
    
    # Detectar formato do arquivo existente
    existing_is_multilingual = is_multilingual_format(existing)
    new_is_multilingual = isinstance(new_data, dict) and any(isinstance(v, dict) for v in new_data.values())
    
    # Se ambos são multilíngues, mesclar por idioma
    if existing_is_multilingual and new_is_multilingual:
        merged = existing.copy()
        # Preservar metadados existentes
        metadata = {k: v for k, v in existing.items() if k.startswith('_')}
        merged = {**metadata}
        
        # Mesclar cada idioma
        for lang_code in new_languages or new_data.keys():
            if lang_code not in merged:
                merged[lang_code] = {}
            
            existing_lang = existing.get(lang_code, {})
            new_lang = new_data.get(lang_code, {})
            
            merged_lang = existing_lang.copy()
            for term, synonyms in new_lang.items():
                if term in merged_lang:
                    existing_syns = set(merged_lang[term])
                    new_syns = set(synonyms)
                    merged_lang[term] = sorted(list(existing_syns | new_syns))
                else:
                    merged_lang[term] = synonyms
            
            merged[lang_code] = merged_lang
        
        return merged
    
    # Se existente é monolíngue e novo é multilíngue, converter existente
    elif not existing_is_multilingual and new_is_multilingual:
        # Separar metadados
        metadata = {k: v for k, v in existing.items() if k.startswith('_')}
        terms = {k: v for k, v in existing.items() if not k.startswith('_')}
        
        # Tentar detectar idioma dos termos existentes (heurística simples)
        # Por padrão, assumir que são dados manuais em português
        detected_lang = 'pt'  # Fallback para português
        
        merged = {**metadata}
        merged[detected_lang] = terms
        
        # Adicionar novos idiomas
        for lang_code, lang_data in new_data.items():
            if lang_code not in merged:
                merged[lang_code] = {}
            merged[lang_code].update(lang_data)
        
        return merged
    
    # Se ambos são monolíngues, mesclar normalmente
    else:
        merged = existing.copy()
        for term, synonyms in new_data.items():
            if term in merged:
                existing_syns = set(merged[term])
                new_syns = set(synonyms)
                merged[term] = sorted(list(existing_syns | new_syns))
            else:
                merged[term] = synonyms
        return merged

def main():
    parser = argparse.ArgumentParser(description='Converte dump SQL do OpenThesaurus para JSON')
    parser.add_argument('--input', '-i', required=True, help='Arquivo SQL de entrada')
    parser.add_argument('--output', '-o', required=True, help='Arquivo JSON de saída')
    parser.add_argument('--language', '-l', default=None,
                       help='Idioma a processar (ex: en, de). Pode ser usado múltiplas vezes ou separado por vírgula')
    parser.add_argument('--languages', default=None,
                       help='Lista de idiomas separados por vírgula (ex: en,de,pt). Sobrescreve --language')
    parser.add_argument('--multilingual', action='store_true',
                       help='Modo multilíngue: processa todos os idiomas disponíveis no dump')
    parser.add_argument('--max-synonyms', '-m', type=int, default=20,
                       help='Número máximo de sinônimos por termo (padrão: 20)')
    parser.add_argument('--remove-accents', action='store_true',
                       help='Remover acentos dos termos')
    parser.add_argument('--merge-existing', action='store_true',
                       help='Mesclar com arquivo JSON existente')
    
    args = parser.parse_args()
    
    # Determinar idiomas a processar
    target_languages = None
    if args.multilingual:
        target_languages = []  # Vazio = detectar todos automaticamente
    elif args.languages:
        target_languages = [lang.strip() for lang in args.languages.split(',')]
    elif args.language:
        # Suportar múltiplas ocorrências de --language ou separado por vírgula
        if ',' in args.language:
            target_languages = [lang.strip() for lang in args.language.split(',')]
        else:
            target_languages = [args.language]
    else:
        # Padrão: inglês (compatibilidade com versão antiga)
        target_languages = ['en']
    
    is_multilingual_mode = len(target_languages) > 1 or args.multilingual
    
    # Converter
    synonyms_data = parse_sql_dump(
        args.input,
        target_languages=target_languages if not args.multilingual else None,
        max_synonyms=args.max_synonyms,
        remove_accents=args.remove_accents
    )
    
    if synonyms_data is None:
        sys.exit(1)
    
    # Determinar formato dos dados retornados
    # parse_sql_dump retorna:
    # - Se múltiplos idiomas: {lang_code: {term: [synonyms]}}
    # - Se um idioma: {term: [synonyms]}
    is_data_multilingual = isinstance(synonyms_data, dict) and any(
        isinstance(v, dict) and not k.startswith('_') 
        for k, v in synonyms_data.items()
    )
    
    # Preparar estrutura multilíngue
    if is_multilingual_mode:
        if is_data_multilingual:
            # Já está no formato multilíngue
            multilingual_data = synonyms_data
            detected_languages = [k for k in multilingual_data.keys() if not k.startswith('_')]
        else:
            # Converter monolíngue para multilíngue
            detected_languages = target_languages if target_languages else ['en']
            multilingual_data = {}
            if len(detected_languages) == 1:
                multilingual_data[detected_languages[0]] = synonyms_data
            else:
                # Não deveria acontecer, mas tratar caso
                multilingual_data[detected_languages[0]] = synonyms_data
    else:
        # Modo monolíngue: manter formato simples ou converter se necessário
        if is_data_multilingual:
            # Se retornou multilíngue mas queremos monolíngue, pegar primeiro idioma
            lang_keys = [k for k in synonyms_data.keys() if not k.startswith('_')]
            if lang_keys:
                multilingual_data = synonyms_data[lang_keys[0]]
                detected_languages = [lang_keys[0]]
            else:
                multilingual_data = synonyms_data
                detected_languages = target_languages if target_languages else ['en']
        else:
            multilingual_data = synonyms_data
            detected_languages = target_languages if target_languages else ['en']
    
    # Adicionar metadados se modo multilíngue
    if is_multilingual_mode:
        from datetime import datetime
        metadata = {
            '_metadata': {
                'languages': detected_languages,
                'license': 'LGPL',
                'source': 'OpenThesaurus (https://www.openthesaurus.de/)',
                'last_updated': datetime.now().strftime('%Y-%m-%d'),
                'format': 'multilingual'
            }
        }
        multilingual_data = {**metadata, **multilingual_data}
    
    # Mesclar se solicitado
    if args.merge_existing:
        print("\n5. Mesclando com arquivo existente...")
        multilingual_data = merge_with_existing(args.output, multilingual_data, detected_languages)
        if is_multilingual_mode:
            total_terms = sum(len(lang_data) for lang_code, lang_data in multilingual_data.items() 
                            if not lang_code.startswith('_') and isinstance(lang_data, dict))
            print(f"  Total após mesclagem: {total_terms:,} termos em {len(detected_languages)} idiomas")
        else:
            total_terms = len([k for k in multilingual_data.keys() if not k.startswith('_')])
            print(f"  Total após mesclagem: {total_terms:,} termos")
    
    # Salvar JSON
    print(f"\n6. Salvando em {args.output}...")
    with open(args.output, 'w', encoding='utf-8') as f:
        json.dump(multilingual_data, f, ensure_ascii=False, indent=2)
    
    file_size = len(json.dumps(multilingual_data, ensure_ascii=False).encode('utf-8'))
    print(f"  Arquivo salvo: {file_size / 1024:.1f} KB")
    print("\n✓ Conversão concluída!")

if __name__ == '__main__':
    main()

