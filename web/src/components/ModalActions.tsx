import { Button, Group } from '@mantine/core';

/** The Cancel / submit row at the bottom of a form modal. */
export function ModalActions({
  submitLabel,
  loading,
  disabled,
  onCancel,
}: {
  submitLabel: string;
  loading?: boolean;
  disabled?: boolean;
  onCancel: () => void;
}) {
  return (
    <Group justify="flex-end" mt="md">
      <Button variant="default" onClick={onCancel}>
        Cancel
      </Button>
      <Button type="submit" loading={loading} disabled={disabled}>
        {submitLabel}
      </Button>
    </Group>
  );
}
