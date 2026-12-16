import { RichTextEditorContent } from "../editor/RichTextEditorContent";

export default function EventDescription({ description }: { description: string }) {
  return (
    <div className="break-words">
      <h2 className="mb-3 text-xl font-bold tracking-tight">About</h2>
      <RichTextEditorContent description={description} />
    </div>
  );
}
