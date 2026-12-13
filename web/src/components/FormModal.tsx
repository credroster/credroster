import { Modal } from '@mantine/core';
import type { ReactNode } from 'react';

interface Props {
  opened: boolean;
  title: string;
  onClose: () => void;
  size?: 'sm' | 'md' | 'lg' | 'xl';
  children: ReactNode;
}

/**
 * Every form opens in a centered modal. The form lives inside it, so its state is discarded when the modal closes and
 * a reopened modal always starts empty.
 */
export function FormModal({ opened, title, onClose, size = 'md', children }: Props) {
  return (
    <Modal opened={opened} onClose={onClose} title={title} size={size} centered>
      {children}
    </Modal>
  );
}
