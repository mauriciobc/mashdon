import json
import os
import sys
import argparse
import time

def load_json(filepath):
    try:
        print(f"Loading JSON from {filepath}...")
        start = time.time()
        with open(filepath, 'r', encoding='utf-8') as f:
            data = json.load(f)
        elapsed = time.time() - start
        print(f"✓ Loaded in {elapsed:.2f}s")
        return data
    except Exception as e:
        print(f"Error reading {filepath}: {e}")
        sys.exit(1)

def save_json(data, filepath):
    try:
        with open(filepath, 'w', encoding='utf-8') as f:
            # separators=(',', ':') removes whitespace to save file size
            json.dump(data, f, ensure_ascii=False, separators=(',', ':'))
        print(f"Success: Wrote to {filepath}")
    except Exception as e:
        print(f"Error writing {filepath}: {e}")
        sys.exit(1)

def process_language_block(raw_dict, lang_name="unknown"):
    """
    Takes a dictionary of term -> [synonyms] and returns a
    fully expanded, bidirectional, clique-enforced dictionary.
    """
    total_terms = len(raw_dict)
    print(f"    Processing {total_terms:,} terms...", end="", flush=True)
    start_time = time.time()
    
    # 1. Build initial Adjacency List (Set-based)
    adj = {}
    processed = 0
    last_progress = 0
    
    # Initialize all terms present in keys
    for term in raw_dict:
        t = term.lower().strip()
        if not t: continue
        if t not in adj: adj[t] = set()
        
        # Add forward links
        for syn in raw_dict[term]:
            s = syn.lower().strip()
            if not s or s == t: continue
            adj[t].add(s)

            # Initialize target if not exists
            if s not in adj: adj[s] = set()
        
        processed += 1
        # Show progress every 10%
        progress = (processed * 100) // total_terms
        if progress >= last_progress + 10:
            print(f" {progress}%", end="", flush=True)
            last_progress = progress
    
    print(" ✓", flush=True)
    print(f"    Phase 1: Built adjacency list ({len(adj):,} nodes)", end="", flush=True)
    
    # 2. Enforce Bidirectionality (Phase 1)
    # If A -> B, ensure B -> A
    # We iterate a copy of keys to avoid modification issues
    bidirectional_start = time.time()
    for term in list(adj.keys()):
        neighbors = list(adj[term])
        for neighbor in neighbors:
            adj[neighbor].add(term)
    
    bidirectional_time = time.time() - bidirectional_start
    print(f" (bidirectional in {bidirectional_time:.2f}s)")

    # 3. Sibling Clique Expansion (Phase 2)
    # The JSON structure implies that if "happy": ["joyful", "glad"],
    # then "joyful" and "glad" are synonyms.
    # We enforce that all children of a node become siblings.
    # Note: We do NOT do full transitive closure (A->B->C->D) to avoid semantic drift.
    # We only expand based on the explicit groupings in the source file.
    
    print(f"    Phase 2: Building source groups...", end="", flush=True)
    clique_start = time.time()
    
    # We need a stable snapshot of the original groupings to define the cliques
    source_groups = []
    for term, syns in raw_dict.items():
        t = term.lower().strip()
        group = set(s.lower().strip() for s in syns)
        group.add(t)
        # Filter empty
        group = {x for x in group if x}
        if len(group) > 1:
            source_groups.append(group)
    
    print(f" {len(source_groups):,} groups", flush=True)
    print(f"    Phase 3: Expanding cliques...", end="", flush=True)
    
    clique_expanded = 0
    for group in source_groups:
        group_list = list(group)
        for i in range(len(group_list)):
            u = group_list[i]
            for j in range(i + 1, len(group_list)):
                v = group_list[j]
                # Ensure u and v are connected
                if u not in adj: adj[u] = set()
                if v not in adj: adj[v] = set()
                if v not in adj[u]:  # Avoid duplicate work
                    adj[u].add(v)
                    adj[v].add(u)
                    clique_expanded += 1
    
    clique_time = time.time() - clique_start
    print(f" {clique_expanded:,} edges added ({clique_time:.2f}s)")

    # 4. Convert to sorted lists for deterministic output
    print(f"    Phase 4: Converting to output format...", end="", flush=True)
    convert_start = time.time()
    output = {}
    for term, syn_set in adj.items():
        if syn_set:
            output[term] = sorted(list(syn_set))
    
    convert_time = time.time() - convert_start
    total_time = time.time() - start_time
    print(f" ({len(output):,} terms in {convert_time:.2f}s)")
    print(f"    ✓ Completed in {total_time:.2f}s ({len(output):,} final terms from {total_terms:,} input)")
            
    return output

def main():
    parser = argparse.ArgumentParser(description="Optimize Synonym JSON for Android.")
    parser.add_argument("input", help="Path to input synonyms.json")
    parser.add_argument("output", help="Path to output optimized.json")
    args = parser.parse_args()

    if not os.path.exists(args.input):
        print(f"Error: Input file {args.input} not found.")
        sys.exit(1)

    print(f"Processing {args.input}...")
    data = load_json(args.input)
    
    final_data = {}
    
    # Heuristic: Is this multilingual?
    # If the first non-metadata value is a Dict, it's multilingual.
    is_multilingual = False
    for k, v in data.items():
        if k.startswith("_"): continue
        if isinstance(v, dict):
            is_multilingual = True
        break
    
    # Preserve metadata
    for k, v in data.items():
        if k.startswith("_"):
            final_data[k] = v

    if is_multilingual:
        print("Format: Multilingual")
        languages = [k for k in data.keys() if not k.startswith("_") and isinstance(data[k], dict)]
        print(f"Found {len(languages)} language(s): {', '.join(languages)}")
        
        for idx, lang in enumerate(languages, 1):
            content = data[lang]
            print(f"\n[{idx}/{len(languages)}] Processing language: {lang}")
            final_data[lang] = process_language_block(content, lang)
    else:
        print("Format: Monolingual (Legacy)")
        # Filter out metadata for processing
        terms_only = {k: v for k, v in data.items() if not k.startswith("_") and isinstance(v, list)}
        print(f"Processing monolingual dictionary...")
        final_data.update(process_language_block(terms_only, "legacy"))

    print(f"\nSaving to {args.output}...")
    save_start = time.time()
    save_json(final_data, args.output)
    save_time = time.time() - save_start
    
    # Calculate file sizes
    input_size = os.path.getsize(args.input) / (1024 * 1024)  # MB
    output_size = os.path.getsize(args.output) / (1024 * 1024)  # MB
    print(f"✓ Saved in {save_time:.2f}s")
    print(f"  Input:  {input_size:.2f} MB")
    print(f"  Output: {output_size:.2f} MB ({((output_size/input_size - 1) * 100):+.1f}%)")

if __name__ == "__main__":
    main()