import json
import glob
import os
from collections import Counter

LOG_DIR = 'feed_chef_logs'

def check_duplicates():
    files = glob.glob(os.path.join(LOG_DIR, '*.json'))
    total_dupes = 0
    
    for f in files:
        with open(f, 'r') as reader:
            try:
                data = json.load(reader)
                decisions = data.get('stages', {}).get('kitchen', {}).get('decisions', [])
                
                post_ids = [d.get('post_id') for d in decisions if d.get('post_id')]
                counts = Counter(post_ids)
                
                dupes = {pid: count for pid, count in counts.items() if count > 1}
                
                if dupes:
                    print(f"File {os.path.basename(f)} has duplicates: {dupes}")
                    total_dupes += len(dupes)
            except Exception as e:
                print(f"Error processing {f}: {e}")

    if total_dupes == 0:
        print("No duplicates found in any log file.")
    else:
        print(f"Found {total_dupes} files with duplicates.")

if __name__ == "__main__":
    check_duplicates()
