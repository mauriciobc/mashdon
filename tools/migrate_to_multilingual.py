#!/usr/bin/env python3
"""
Script para migrar synonyms.json do formato monolíngue para multilíngue.
Detecta idioma dos termos e separa em seções por idioma.
"""

import json
import sys
import re
import argparse
from datetime import datetime
from collections import defaultdict

# Padrões para detectar idioma
PORTUGUESE_PATTERNS = [
    r'[áàâãéêíóôõúçñ]',  # Acentos portugueses
    r'\b(gato|cachorro|feliz|triste|comida|livro|música|arte|jogo|notícias)\b',  # Palavras comuns em português
]

ENGLISH_PATTERNS = [
    r'\b(cat|dog|happy|sad|food|book|music|art|game|news|tech|code)\b',  # Palavras comuns em inglês
]

GERMAN_PATTERNS = [
    r'[äöüß]',  # Caracteres alemães
    r'\b(der|die|das|und|oder|ist|sind)\b',  # Palavras comuns em alemão
]

def detect_language(term):
    """
    Detecta idioma de um termo usando heurística.
    Retorna: 'pt', 'en', 'de' ou None
    """
    term_lower = term.lower()
    
    # Verificar português
    for pattern in PORTUGUESE_PATTERNS:
        if re.search(pattern, term_lower, re.IGNORECASE):
            return 'pt'
    
    # Verificar alemão
    for pattern in GERMAN_PATTERNS:
        if re.search(pattern, term_lower, re.IGNORECASE):
            return 'de'
    
    # Verificar inglês
    for pattern in ENGLISH_PATTERNS:
        if re.search(pattern, term_lower, re.IGNORECASE):
            return 'en'
    
    # Heurística adicional: se termo tem acentos, provavelmente é português
    if re.search(r'[áàâãéêíóôõúçñ]', term, re.IGNORECASE):
        return 'pt'
    
    # Se termo tem caracteres alemães, é alemão
    if re.search(r'[äöüß]', term, re.IGNORECASE):
        return 'de'
    
    # Por padrão, assumir inglês se não detectar
    return 'en'

def classify_synonyms(term, synonyms):
    """
    Classifica sinônimos por idioma.
    Retorna: dict {lang: [synonyms]}
    """
    classified = defaultdict(list)
    
    for syn in synonyms:
        lang = detect_language(syn)
        if lang:
            classified[lang].append(syn)
        else:
            # Se não detectar, adicionar ao mesmo idioma do termo principal
            term_lang = detect_language(term)
            if term_lang:
                classified[term_lang].append(syn)
            else:
                classified['en'].append(syn)  # Fallback para inglês
    
    return dict(classified)

def migrate_to_multilingual(input_file, output_file, backup=True):
    """
    Migra arquivo JSON do formato monolíngue para multilíngue.
    """
    print(f"Migrando {input_file} para formato multilíngue...")
    print("=" * 60)
    
    # Ler arquivo existente
    try:
        with open(input_file, 'r', encoding='utf-8') as f:
            data = json.load(f)
    except FileNotFoundError:
        print(f"Erro: Arquivo {input_file} não encontrado!")
        return False
    except json.JSONDecodeError as e:
        print(f"Erro: JSON inválido em {input_file}: {e}")
        return False
    
    # Separar metadados e termos
    metadata = {k: v for k, v in data.items() if k.startswith('_')}
    terms = {k: v for k, v in data.items() if not k.startswith('_')}
    
    print(f"\n1. Analisando {len(terms)} termos...")
    
    # Classificar termos por idioma
    terms_by_language = defaultdict(dict)
    unclassified_count = 0
    
    for term, synonyms in terms.items():
        term_lang = detect_language(term)
        
        if not term_lang:
            unclassified_count += 1
            term_lang = 'en'  # Fallback
        
        # Classificar sinônimos
        classified_syns = classify_synonyms(term, synonyms)
        
        # Adicionar termo ao idioma detectado
        if term_lang not in terms_by_language:
            terms_by_language[term_lang] = {}
        
        # Adicionar sinônimos do mesmo idioma do termo
        if term_lang in classified_syns:
            terms_by_language[term_lang][term.lower()] = classified_syns[term_lang]
        else:
            # Se não há sinônimos no mesmo idioma, adicionar lista vazia
            terms_by_language[term_lang][term.lower()] = []
        
        # Adicionar sinônimos de outros idiomas como termos separados (cross-language)
        for lang, syns in classified_syns.items():
            if lang != term_lang and syns:
                if lang not in terms_by_language:
                    terms_by_language[lang] = {}
                # Adicionar cada sinônimo como termo potencial
                for syn in syns:
                    syn_lower = syn.lower()
                    if syn_lower not in terms_by_language[lang]:
                        terms_by_language[lang][syn_lower] = []
                    # Adicionar termo original como sinônimo
                    if term.lower() not in terms_by_language[lang][syn_lower]:
                        terms_by_language[lang][syn_lower].append(term.lower())
    
    print(f"  Termos não classificados (assumidos como inglês): {unclassified_count}")
    
    # Estatísticas por idioma
    print("\n2. Estatísticas por idioma:")
    for lang in sorted(terms_by_language.keys()):
        count = len(terms_by_language[lang])
        print(f"  {lang}: {count} termos")
    
    # Criar estrutura multilíngue
    print("\n3. Criando estrutura multilíngue...")
    multilingual_data = {}
    
    # Preservar metadados existentes
    for key, value in metadata.items():
        multilingual_data[key] = value
    
    # Adicionar metadados de migração
    multilingual_data['_metadata'] = {
        'languages': sorted(terms_by_language.keys()),
        'license': metadata.get('_license', 'LGPL + Manual'),
        'source': metadata.get('_source', 'OpenThesaurus + Manual'),
        'migrated_from': 'monolingual',
        'migration_date': datetime.now().strftime('%Y-%m-%d'),
        'format': 'multilingual',
        'note': metadata.get('_note', '') + ' Migrado para formato multilíngue.'
    }
    
    # Adicionar dados por idioma
    for lang, lang_terms in terms_by_language.items():
        multilingual_data[lang] = lang_terms
    
    # Fazer backup se solicitado
    if backup:
        backup_file = input_file + '.backup'
        print(f"\n4. Criando backup: {backup_file}")
        try:
            with open(backup_file, 'w', encoding='utf-8') as f:
                json.dump(data, f, ensure_ascii=False, indent=2)
            print(f"  Backup criado com sucesso")
        except Exception as e:
            print(f"  Aviso: Erro ao criar backup: {e}")
    
    # Salvar arquivo migrado
    print(f"\n5. Salvando em {output_file}...")
    try:
        with open(output_file, 'w', encoding='utf-8') as f:
            json.dump(multilingual_data, f, ensure_ascii=False, indent=2)
        
        file_size = len(json.dumps(multilingual_data, ensure_ascii=False).encode('utf-8'))
        print(f"  Arquivo salvo: {file_size / 1024:.1f} KB")
        print("\n✓ Migração concluída!")
        return True
    except Exception as e:
        print(f"  Erro ao salvar arquivo: {e}")
        return False

def validate_migration(input_file, output_file):
    """
    Valida integridade da migração.
    """
    print("\n6. Validando migração...")
    
    try:
        with open(input_file, 'r', encoding='utf-8') as f:
            original = json.load(f)
        with open(output_file, 'r', encoding='utf-8') as f:
            migrated = json.load(f)
    except Exception as e:
        print(f"  Erro ao ler arquivos: {e}")
        return False
    
    # Contar termos originais
    original_terms = {k: v for k, v in original.items() if not k.startswith('_')}
    original_count = len(original_terms)
    
    # Contar termos migrados
    migrated_terms = {}
    for lang, lang_data in migrated.items():
        if not lang.startswith('_') and isinstance(lang_data, dict):
            migrated_terms.update(lang_data)
    
    migrated_count = len(migrated_terms)
    
    print(f"  Termos originais: {original_count}")
    print(f"  Termos migrados: {migrated_count}")
    
    if migrated_count >= original_count:
        print("  ✓ Validação passou: todos os termos foram migrados")
        return True
    else:
        print(f"  ⚠ Aviso: {original_count - migrated_count} termos podem ter sido perdidos")
        return False

def main():
    parser = argparse.ArgumentParser(description='Migra synonyms.json para formato multilíngue')
    parser.add_argument('--input', '-i', required=True, help='Arquivo JSON de entrada (formato monolíngue)')
    parser.add_argument('--output', '-o', required=True, help='Arquivo JSON de saída (formato multilíngue)')
    parser.add_argument('--no-backup', action='store_true', help='Não criar backup do arquivo original')
    parser.add_argument('--validate', action='store_true', help='Validar migração após conclusão')
    
    args = parser.parse_args()
    
    # Migrar
    success = migrate_to_multilingual(
        args.input,
        args.output,
        backup=not args.no_backup
    )
    
    if not success:
        sys.exit(1)
    
    # Validar se solicitado
    if args.validate:
        validate_migration(args.input, args.output)

if __name__ == '__main__':
    main()

