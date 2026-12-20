<!-- ページの上端から垂れるリボン。色で入っているフォルダを示す -->
<script lang="ts">
  let { color, width, length }: { color: string; width: number; length: number } = $props();
</script>

<div
  style:width="{width}px"
  style:height="{length}px"
  style:background={color}
  style:clip-path="polygon(0 0, 100% 0, 100% 100%, 50% calc(100% - {width * 0.45}px), 0 100%)"
></div>
