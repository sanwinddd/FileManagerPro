package com.filemanager.adapters;

import android.content.Context;
import android.graphics.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.filemanager.models.FileItem;
import com.filemanager.utils.ThemeManager;
import com.filemanager.utils.ThumbnailCache;

import java.text.SimpleDateFormat;
import java.util.*;

public class FileAdapter extends RecyclerView.Adapter<FileAdapter.VH> {

    public interface Listener {
        void onItemClick(FileItem item, int pos);
        void onItemLongClick(FileItem item, int pos);
    }

    public static final int MODE_LIST   = 0;
    public static final int MODE_GRID   = 1;
    public static final int MODE_DETAIL = 2;

    private List<FileItem> items = new ArrayList<>();
    private final Context ctx;
    private Listener listener;
    private int viewMode = MODE_LIST;
    private boolean selectionMode = false;
    private final SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
    private final ThumbnailCache thumbCache = ThumbnailCache.getInstance();

    public FileAdapter(Context ctx) { this.ctx = ctx; setHasStableIds(true); }

    public void setListener(Listener l)         { this.listener = l; }
    public void setViewMode(int mode)            { this.viewMode = mode; notifyDataSetChanged(); }
    public int  getViewMode()                    { return viewMode; }
    public void setSelectionMode(boolean sel)    { this.selectionMode = sel; notifyDataSetChanged(); }

    public void setItems(List<FileItem> list) {
        this.items = list != null ? list : new ArrayList<>();
        notifyDataSetChanged();
    }

    public List<FileItem> getItems() { return items; }

    public List<FileItem> getSelectedItems() {
        List<FileItem> sel = new ArrayList<>();
        for (FileItem fi : items) if (fi.isSelected()) sel.add(fi);
        return sel;
    }

    public void selectAll()   { for (FileItem fi : items) fi.setSelected(true);  notifyDataSetChanged(); }
    public void clearSelect() { for (FileItem fi : items) fi.setSelected(false); notifyDataSetChanged(); }

    public int selectedCount() {
        int c = 0; for (FileItem fi : items) if (fi.isSelected()) c++; return c;
    }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(viewMode == MODE_GRID ? buildGridCell() : buildListRow(viewMode == MODE_DETAIL));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        if (position >= items.size()) return;
        FileItem fi = items.get(position);
        int bgColor = fi.isSelected()
                ? ThemeManager.colorPrimaryContainer(ctx)
                : (position % 2 == 0 ? ThemeManager.colorSurface(ctx) : ThemeManager.colorSurfaceVariant(ctx));
        h.itemView.setBackgroundColor(bgColor);
        if (viewMode == MODE_GRID) bindGrid(h, fi);
        else bindList(h, fi);
        h.itemView.setOnClickListener(v -> { if (listener != null) listener.onItemClick(fi, h.getAdapterPosition()); });
        h.itemView.setOnLongClickListener(v -> { if (listener != null) listener.onItemLongClick(fi, h.getAdapterPosition()); return true; });
    }

    private void bindGrid(VH h, FileItem fi) {
        ImageView thumb = h.itemView.findViewWithTag("thumb");
        TextView emoji  = h.itemView.findViewWithTag("emoji");
        TextView name   = h.itemView.findViewWithTag("name");
        View selOverlay = h.itemView.findViewWithTag("sel_overlay");

        boolean isVisual = fi.getType() == FileItem.FileType.IMAGE || fi.getType() == FileItem.FileType.VIDEO;
        if (isVisual && thumb != null) {
            thumb.setVisibility(View.VISIBLE);
            if (emoji != null) emoji.setVisibility(View.GONE);
            thumb.setImageBitmap(null);
            Bitmap cached = thumbCache.get(fi.getPath(), (path, bmp) -> {
                int idx = items.indexOf(fi); if (idx >= 0) notifyItemChanged(idx);
            });
            if (cached != null) thumb.setImageBitmap(cached);
            else thumb.setBackgroundColor(ThemeManager.colorSurfaceVariant(ctx));
        } else {
            if (thumb != null) thumb.setVisibility(View.GONE);
            if (emoji != null) { emoji.setVisibility(View.VISIBLE); emoji.setText(fi.getEmoji()); }
        }
        if (name != null) { name.setText(fi.getName()); name.setTextColor(ThemeManager.fileColor(ctx, fi.getType())); }
        if (selOverlay != null) selOverlay.setVisibility(fi.isSelected() ? View.VISIBLE : View.GONE);
    }

    private void bindList(VH h, FileItem fi) {
        ImageView thumb    = h.itemView.findViewWithTag("thumb");
        TextView emoji     = h.itemView.findViewWithTag("emoji");
        TextView name      = h.itemView.findViewWithTag("name");
        TextView sub       = h.itemView.findViewWithTag("sub");
        CheckBox checkbox  = h.itemView.findViewWithTag("check");

        boolean isVisual = fi.getType() == FileItem.FileType.IMAGE || fi.getType() == FileItem.FileType.VIDEO;
        if (isVisual && thumb != null) {
            thumb.setVisibility(View.VISIBLE);
            if (emoji != null) emoji.setVisibility(View.GONE);
            thumb.setImageBitmap(null);
            Bitmap cached = thumbCache.get(fi.getPath(), (path, bmp) -> {
                int idx = items.indexOf(fi); if (idx >= 0) notifyItemChanged(idx);
            });
            if (cached != null) { thumb.setImageBitmap(cached); thumb.setBackgroundColor(Color.TRANSPARENT); }
            else thumb.setBackgroundColor(ThemeManager.colorSurfaceVariant(ctx));
        } else {
            if (thumb != null) thumb.setVisibility(View.GONE);
            if (emoji != null) { emoji.setVisibility(View.VISIBLE); emoji.setText(fi.getEmoji()); }
        }
        if (name != null) {
            name.setText(fi.getName());
            name.setTextColor(ThemeManager.fileColor(ctx, fi.getType()));
            name.setTypeface(fi.isDirectory() ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (sub != null) {
            if (viewMode == MODE_DETAIL) {
                String ext = fi.getExtension().isEmpty() ? (fi.isDirectory() ? "文件夹" : "文件") : fi.getExtension().toUpperCase();
                sub.setText(fi.getFormattedSize() + "  |  " + sdf.format(new Date(fi.getLastModified())) + "  |  " + ext);
            } else {
                sub.setText(fi.isDirectory() ? "" : fi.getFormattedSize() + "   " + sdf.format(new Date(fi.getLastModified())));
            }
            sub.setTextColor(ThemeManager.colorOnSurfaceVariant(ctx));
        }
        if (checkbox != null) {
            checkbox.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
            checkbox.setOnCheckedChangeListener(null);
            checkbox.setChecked(fi.isSelected());
            checkbox.setOnCheckedChangeListener((btn, checked) -> {
                fi.setSelected(checked);
                if (listener != null) listener.onItemClick(fi, h.getAdapterPosition());
            });
        }
    }

    @Override public int getItemCount()      { return items.size(); }
    @Override public long getItemId(int pos) { return pos < items.size() ? items.get(pos).getPath().hashCode() : pos; }

    private View buildListRow(boolean detail) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        CheckBox cb = new CheckBox(ctx); cb.setTag("check"); cb.setVisibility(View.GONE);
        row.addView(cb, new LinearLayout.LayoutParams(dp(36), dp(36)));

        ImageView thumb = new ImageView(ctx); thumb.setTag("thumb"); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP); thumb.setVisibility(View.GONE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(40), dp(40)); tlp.setMargins(0,0,dp(6),0);
        row.addView(thumb, tlp);

        TextView emoji = new TextView(ctx); emoji.setTag("emoji"); emoji.setTextSize(22); emoji.setPadding(dp(2),0,dp(8),0);
        row.addView(emoji, new LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout textCol = new LinearLayout(ctx); textCol.setOrientation(LinearLayout.VERTICAL);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView nameV = new TextView(ctx); nameV.setTag("name"); nameV.setTextSize(detail ? 14 : 15); nameV.setSingleLine(true); nameV.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        textCol.addView(nameV);

        TextView subV = new TextView(ctx); subV.setTag("sub"); subV.setTextSize(11); subV.setSingleLine(true);
        textCol.addView(subV);

        View divider = new View(ctx); divider.setTag("divider");
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return root;
    }

    private View buildGridCell() {
        FrameLayout root = new FrameLayout(ctx); root.setPadding(dp(2),dp(2),dp(2),dp(2));
        LinearLayout inner = new LinearLayout(ctx); inner.setOrientation(LinearLayout.VERTICAL); inner.setGravity(android.view.Gravity.CENTER);
        root.addView(inner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView thumb = new ImageView(ctx); thumb.setTag("thumb"); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP); thumb.setVisibility(View.GONE);
        inner.addView(thumb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(68)));

        TextView emoji = new TextView(ctx); emoji.setTag("emoji"); emoji.setTextSize(28); emoji.setGravity(android.view.Gravity.CENTER);
        inner.addView(emoji, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        TextView name = new TextView(ctx); name.setTag("name"); name.setTextSize(11); name.setGravity(android.view.Gravity.CENTER); name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END); name.setPadding(dp(3),dp(2),dp(3),dp(4));
        inner.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View sel = new View(ctx); sel.setTag("sel_overlay"); sel.setBackgroundColor(Color.argb(80,103,80,164)); sel.setVisibility(View.GONE);
        root.addView(sel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private int dp(int val) { return Math.round(val * ctx.getResources().getDisplayMetrics().density); }
    static class VH extends RecyclerView.ViewHolder { VH(@NonNull View v) { super(v); } }
}
