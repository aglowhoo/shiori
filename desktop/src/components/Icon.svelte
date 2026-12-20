<script module lang="ts">
  // 形はスマホ版（Icons.kt）と同じ
  const PATHS = {
    search: "M11,4 a7,7 0 1,0 0.01,0 Z M16.2,16.2 L20.5,20.5",
    plus: "M12,5 V19 M5,12 H19",
    close: "M6,6 L18,18 M18,6 L6,18",
    trash: "M4,7 H20 M9.5,7 V4 H14.5 V7 M6,7 L7,20 H17 L18,7 M10.2,11 V16 M13.8,11 V16",
    edit: "M4.5,19.5 L5.5,15.2 L16,4.7 L19.3,8 L8.8,18.5 Z M13.6,7.1 L16.9,10.4",
    settings:
      "M4,8 H11 M17,8 H20 M14,5 a3,3 0 1,0 0.01,0 Z M4,16 H7 M13,16 H20 M10,13 a3,3 0 1,0 0.01,0 Z",
    back: "M20,12 H4.5 M11,5.5 L4.5,12 L11,18.5",
    refresh: "M19.5,12 A7.5,7.5 0 1,1 17.2,6.6 L19.5,8.8 M19.5,4 V8.8 H14.7",
    keep: "M12,4 V14.5 M7.2,10 L12,14.8 L16.8,10 M4.5,19.5 H19.5",
    read: "M5,5.5 H19 M5,10 H19 M5,14.5 H19 M5,19 H13",
    copy: "M8.5,8.5 H19.5 V19.5 H8.5 Z M15.5,8.5 V4.5 H4.5 V15.5 H8.5",
    move: "M4,6 H10 L12,8.5 H20 V19 H4 Z M8.5,13.7 H15 M12.6,11.2 L15.1,13.7 L12.6,16.2",
    open: "M14,4.5 H19.5 V10 M19.5,4.5 L11,13 M9.5,5.5 H4.5 V19.5 H18.5 V14.5",
  };
</script>

<script lang="ts">
  let { name, size = 20 }: { name: keyof typeof PATHS; size?: number } = $props();
</script>

<svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true">
  <path d={PATHS[name]} fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
</svg>
