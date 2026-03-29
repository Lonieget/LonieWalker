package com.lonie.walker;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public class LocationAdapter extends RecyclerView.Adapter<LocationAdapter.ViewHolder> {

    private List<LocationItem> locationList;
    private OnItemClickListener listener;
    private OnItemLongClickListener longClickListener;

    // 定義點擊介面，讓 MainActivity 決定點了要做什麼
    public interface OnItemClickListener {
        void onItemClick(LocationItem item);
    }

    // 定義長按介面
    public interface OnItemLongClickListener {
        void onItemLongClick(LocationItem item, int position);
    }

    public LocationAdapter(List<LocationItem> list, OnItemClickListener listener) {
        this.locationList = list;
        this.listener = listener;
    }

    public void setOnItemLongClickListener(OnItemLongClickListener longClickListener) {
        this.longClickListener = longClickListener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_location, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        LocationItem item = locationList.get(position);
        holder.tvName.setText(item.name);
        holder.tvCoords.setText(String.format("%.4f, %.4f", item.lat, item.lon));
        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
        holder.itemView.setOnLongClickListener(v -> {
            if (longClickListener != null) {
                longClickListener.onItemLongClick(item, holder.getAdapterPosition());
            }
            return true;
        });
    }

    @Override
    public int getItemCount() { return locationList.size(); }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvName, tvCoords;
        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_item_name);
            tvCoords = itemView.findViewById(R.id.tv_item_coords);
        }
    }
}