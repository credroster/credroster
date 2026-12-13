import { Alert } from '@mantine/core';

export function FormError({ error }: { error: Error | null | undefined }) {
  if (!error) return null;
  return (
    <Alert color="red" role="alert">
      {error.message}
    </Alert>
  );
}
