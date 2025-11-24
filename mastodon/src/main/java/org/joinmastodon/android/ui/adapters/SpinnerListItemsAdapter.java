package org.joinmastodon.android.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.SpinnerAdapter;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.model.viewmodel.ListItem;
import org.joinmastodon.android.ui.viewholders.ListItemViewHolder;

public class SpinnerListItemsAdapter<T> extends BaseAdapter implements SpinnerAdapter{
	public final GenericListItemsAdapter<T> actualAdapter;

	public SpinnerListItemsAdapter(GenericListItemsAdapter<T> actualAdapter){
		this.actualAdapter=actualAdapter;
	}

	/**
	 * Wrapper para armazenar o holder e seu viewType na tag da view.
	 * Isso permite verificar se o holder reutilizado é compatível com o tipo de view necessário.
	 */
	private static class HolderAndType{
		final ListItemViewHolder<?> holder;
		final int viewType;

		HolderAndType(ListItemViewHolder<?> holder, int viewType){
			this.holder=holder;
			this.viewType=viewType;
		}
	}

	@Override
	public int getCount(){
		return actualAdapter.getItemCount();
	}

	@Override
	public int getItemViewType(int position){
		return actualAdapter.getItemViewType(position);
	}

	@Override
	public ListItem<T> getItem(int position){
		return actualAdapter.getItem(position);
	}

	@Override
	public long getItemId(int position){
		ListItem<T> item=getItem(position);
		if(item==null)
			return position;
		
		// Usar parentObject como ID estável se disponível (mais confiável)
		if(item.parentObject!=null){
			// Converter hashCode para unsigned long para evitar colisões
			// (ex: hashCode 0 e -1 ambos resultariam em 0 com -(x+1))
			return Integer.toUnsignedLong(item.parentObject.hashCode());
		}
		
		// Fallback: gerar ID estável baseado nas características do item
		// Combinar title, subtitle, titleRes e iconRes para criar um hash único
		// Converter cada componente para unsigned antes de combinar para evitar colisões
		long hash=0;
		if(item.title!=null)
			hash^=Integer.toUnsignedLong(item.title.hashCode());
		if(item.subtitle!=null)
			hash^=Integer.toUnsignedLong(item.subtitle.hashCode())*31L;
		hash^=Integer.toUnsignedLong(item.titleRes)*61L;
		hash^=Integer.toUnsignedLong(item.iconRes)*97L;
		
		// Já é não-negativo devido à conversão unsigned
		return hash;
	}

	@Override
	public boolean hasStableIds(){
		return true;
	}

	@Override
	public View getDropDownView(int position, View convertView, ViewGroup parent){
		int currentViewType=getItemViewType(position);
		
		if(convertView==null){
			// Criar novo holder para o tipo de view necessário
			ListItemViewHolder<?> holder=actualAdapter.createViewHolder(parent, currentViewType);
			actualAdapter.onBindViewHolder(holder, position);
			// Armazenar holder e viewType na tag para validação futura
			holder.itemView.setTag(new HolderAndType(holder, currentViewType));
			return holder.itemView;
		}else{
			// Tentar reutilizar o holder existente, mas verificar compatibilidade do tipo
			Object tag=convertView.getTag();
			ListItemViewHolder<?> holder;
			int storedViewType;
			
			if(tag instanceof HolderAndType){
				// Tag nova com viewType armazenado
				HolderAndType wrapper=(HolderAndType)tag;
				holder=wrapper.holder;
				storedViewType=wrapper.viewType;
			}else if(tag instanceof ListItemViewHolder){
				// Compatibilidade: tag antiga com apenas o holder (sem viewType)
				// Assumir que pode não corresponder e criar novo para segurança
				holder=null;
				storedViewType=-1;
			}else{
				// Tag inválida ou null, criar novo holder
				holder=null;
				storedViewType=-1;
			}
			
			// Se o viewType não corresponde, criar um novo holder
			if(holder==null || storedViewType!=currentViewType){
				holder=actualAdapter.createViewHolder(parent, currentViewType);
				holder.itemView.setTag(new HolderAndType(holder, currentViewType));
			}
			
			// Fazer bind do holder com os dados da posição atual
			actualAdapter.onBindViewHolder(holder, position);
			return holder.itemView;
		}
	}

	@Override
	public View getView(int position, View convertView, ViewGroup parent){
		View view;
		if(convertView==null){
			view=LayoutInflater.from(parent.getContext()).inflate(R.layout.item_spinner, parent, false);
		}else{
			view=convertView;
		}

		ListItem<T> item=getItem(position);
		if(item==null){
			((TextView)view).setText("");
			return view;
		}
		if(item.titleRes!=0)
			((TextView)view).setText(item.titleRes);
		else
			((TextView)view).setText(item.title);

		return view;
	}
}
